package club.ttg.findgame.invitation;

import club.ttg.findgame.account.AuthAccountClient;
import club.ttg.findgame.game.Game;
import club.ttg.findgame.game.GameNotFoundException;
import club.ttg.findgame.game.GameRepository;
import club.ttg.findgame.game.GameStatus;
import club.ttg.findgame.game.GameVisibility;
import club.ttg.findgame.invitation.api.CreateGameInvitationsRequest;
import club.ttg.findgame.invitation.api.GameInvitationResponse;
import club.ttg.findgame.invitation.api.ReceivedInvitationResponse;
import club.ttg.findgame.notification.NotificationService;
import club.ttg.findgame.notification.NotificationType;
import club.ttg.findgame.registration.GameRegistrationRepository;
import club.ttg.findgame.registration.GameRegistrationService;
import club.ttg.findgame.registration.RegistrationStatus;
import club.ttg.findgame.registration.SessionRegistrationAccessDeniedException;
import club.ttg.findgame.registration.api.CreateGameRegistrationRequest;
import club.ttg.findgame.registration.api.GameRegistrationResponse;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Приглашения мастера в свою игру.
 *
 * Мастер зовёт людей по почте или по нику на сайте — не больше, чем у него
 * свободных мест. Неотвеченное приглашение держит место так же, как поданная
 * заявка: пока приглашённый думает, место не уйдёт постороннему. Согласие
 * сразу вводит игрока в состав, отказ и отзыв мастером место освобождают.
 * О любом ответе мастер узнаёт уведомлением в ленте каталога.
 */
@Service
public class GameInvitationService {

    private final GameInvitationRepository repository;
    private final GameRepository gameRepository;
    private final GameRegistrationRepository registrationRepository;
    private final GameRegistrationService registrationService;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher events;
    private final AuthAccountClient accountClient;

    public GameInvitationService(
            GameInvitationRepository repository,
            GameRepository gameRepository,
            GameRegistrationRepository registrationRepository,
            GameRegistrationService registrationService,
            NotificationService notificationService,
            ApplicationEventPublisher events,
            AuthAccountClient accountClient
    ) {
        this.repository = repository;
        this.gameRepository = gameRepository;
        this.registrationRepository = registrationRepository;
        this.registrationService = registrationService;
        this.notificationService = notificationService;
        this.events = events;
        this.accountClient = accountClient;
    }

    /**
     * Зовёт людей в игру. Игрокам сайта приходит уведомление, на почту — письмо
     * со ссылкой на игру. Приглашения создаются все разом или ни одного: если
     * кого-то позвать нельзя, мастер узнаёт об этом до того, как ушли письма.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     * @param request Адреса и игроки.
     * @return Созданные приглашения.
     */
    @Transactional
    public List<GameInvitationResponse> invite(
            UUID masterId,
            UUID gameId,
            CreateGameInvitationsRequest request
    ) {
        Game game = ownGameForUpdate(masterId, gameId);

        if (game.getStatus() != GameStatus.OPEN) {
            throw new InvalidInvitationException("Игра закрыта: звать в неё больше нельзя");
        }

        Set<String> emails = normalizeEmails(request.emails());
        Set<UUID> playerIds = request.playerIds() == null
                ? Set.of() : new LinkedHashSet<>(request.playerIds().stream().filter(Objects::nonNull).toList());

        if (emails.isEmpty() && playerIds.isEmpty()) {
            throw new InvalidInvitationException("Укажите, кого позвать: почту или ник игрока");
        }

        long freeSeats = game.getMaxPlayers() - registrationService.takenSeats(gameId);

        if (emails.size() + playerIds.size() > freeSeats) {
            throw new InvalidInvitationException(freeSeats > 0
                    ? "Свободных мест: %d — позвать больше нельзя".formatted(freeSeats)
                    : "Свободных мест в игре нет");
        }

        List<GameInvitation> invitations = new ArrayList<>();

        for (UUID playerId : playerIds) {
            requireInvitablePlayer(game, playerId);
            invitations.add(GameInvitation.forPlayer(gameId, playerId));
        }
        for (String email : emails) {
            if (repository.existsByGameIdAndEmailAndStatus(gameId, email, InvitationStatus.PENDING)) {
                throw new InvalidInvitationException("На %s приглашение уже отправлено".formatted(email));
            }
            if (repository.existsByGameIdAndEmailAndStatus(gameId, email, InvitationStatus.DECLINED)) {
                throw declinedEmail(email);
            }
            invitations.add(GameInvitation.forEmail(gameId, email));
        }
        requireNotDeclinedUnderOtherAddress(gameId, playerIds, emails);

        List<GameInvitation> saved = repository.saveAllAndFlush(invitations);
        game.markActive(Instant.now());

        for (GameInvitation invitation : saved) {
            if (invitation.getPlayerId() != null) {
                notificationService.notifyUser(
                        invitation.getPlayerId(), masterId, NotificationType.GAME_INVITATION_RECEIVED,
                        gameId, game.getTitle(), null, null);
            } else {
                events.publishEvent(new GameInvitationMailRequested(
                        invitation.getEmail(), gameId, game.getTitle(), invitation.getToken(),
                        privateInviteCode(game)));
            }
        }

        return saved.stream().map(GameInvitationService::toResponse).toList();
    }

    /**
     * Приглашения игры глазами мастера: свежие сверху.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     */
    @Transactional(readOnly = true)
    public List<GameInvitationResponse> findAllForMaster(UUID masterId, UUID gameId) {
        Game game = gameRepository.findByIdAndDeletedAtIsNull(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireMaster(game, masterId);

        return repository.findAllByGameIdOrderByCreatedAtDesc(gameId).stream()
                .map(GameInvitationService::toResponse)
                .toList();
    }

    /**
     * Отзывает приглашение, на которое ещё не ответили, освобождая место.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     * @param invitationId Приглашение.
     */
    @Transactional
    public void cancel(UUID masterId, UUID gameId, UUID invitationId) {
        ownGameForUpdate(masterId, gameId);

        GameInvitation invitation = repository.findByIdAndGameId(invitationId, gameId)
                .orElseThrow(InvitationNotFoundException::new);

        if (!invitation.isPending()) {
            throw new InvalidInvitationException("На приглашение уже ответили");
        }

        invitation.close(InvitationStatus.CANCELLED);
        repository.save(invitation);
    }

    /**
     * Неотвеченное приглашение текущего игрока в игру — по нику.
     *
     * @param playerId Игрок из токена.
     * @param gameId Игра.
     */
    @Transactional(readOnly = true)
    public Optional<ReceivedInvitationResponse> findOwn(UUID playerId, UUID gameId) {
        return repository.findFirstByGameIdAndPlayerIdAndStatus(gameId, playerId, InvitationStatus.PENDING)
                .flatMap(invitation -> gameRepository.findByIdAndDeletedAtIsNull(gameId)
                        .map(game -> toReceived(invitation, game)));
    }

    /**
     * Приглашение по ссылке из письма. Токен — секрет ссылки, поэтому
     * ответить по нему можно и не входя на сайт: отказаться, не заводя
     * учётную запись, должно быть просто.
     *
     * @param token Токен из ссылки.
     */
    @Transactional(readOnly = true)
    public ReceivedInvitationResponse findByToken(UUID token) {
        GameInvitation invitation = repository.findByToken(token)
                .orElseThrow(InvitationNotFoundException::new);
        Game game = gameRepository.findByIdAndDeletedAtIsNull(invitation.getGameId())
                .orElseThrow(InvitationNotFoundException::new);

        return toReceived(invitation, game);
    }

    /**
     * Соглашается на приглашение: игрок сразу входит в состав. Место под него
     * держало само приглашение.
     *
     * @param playerId Игрок из токена.
     * @param invitationId Приглашение.
     * @param token Токен из письма; у приглашения по нику не нужен.
     * @param request Как игрок представил персонажа и как с ним связаться.
     * @return Принятая заявка.
     */
    @Transactional
    public GameRegistrationResponse accept(
            UUID playerId,
            UUID invitationId,
            UUID token,
            CreateGameRegistrationRequest request
    ) {
        GameInvitation invitation = pendingAddressedTo(playerId, invitationId, token);
        Game game = gameRepository.findByIdForUpdate(invitation.getGameId())
                .orElseThrow(InvitationNotFoundException::new);

        // Приглашение закрывается раньше, чем заводится заявка: иначе на миг
        // одно и то же место считалось бы дважды.
        invitation.setPlayerId(playerId);
        invitation.close(InvitationStatus.ACCEPTED);
        repository.saveAndFlush(invitation);
        // Позвать могли дважды — по нику и письмом. Второе приглашение место
        // больше не держит: игрок уже в составе.
        repository.findFirstByGameIdAndPlayerIdAndStatus(game.getId(), playerId, InvitationStatus.PENDING)
                .ifPresent(duplicate -> {
                    duplicate.close(InvitationStatus.CANCELLED);
                    repository.saveAndFlush(duplicate);
                });

        GameRegistrationResponse registration = registrationService.joinByInvitation(game, playerId, request);

        notificationService.notifyUser(
                game.getMasterId(), playerId, NotificationType.GAME_INVITATION_ACCEPTED,
                game.getId(), game.getTitle(), null, null, invitation.getEmail());

        return registration;
    }

    /**
     * Отказывается от приглашения, освобождая место. Приглашение по почте
     * можно отклонить и без входа на сайт — по токену из письма.
     *
     * @param playerId Игрок из токена; {@code null} — аноним с токеном.
     * @param invitationId Приглашение.
     * @param token Токен из письма.
     */
    @Transactional
    public void decline(UUID playerId, UUID invitationId, UUID token) {
        GameInvitation invitation = pendingAddressedTo(playerId, invitationId, token);
        Game game = gameRepository.findByIdForUpdate(invitation.getGameId())
                .orElseThrow(InvitationNotFoundException::new);

        if (invitation.getPlayerId() == null) {
            invitation.setPlayerId(playerId);
        }
        invitation.close(InvitationStatus.DECLINED);
        repository.save(invitation);

        notificationService.notifyUser(
                game.getMasterId(), playerId, NotificationType.GAME_INVITATION_DECLINED,
                game.getId(), game.getTitle(), null, null, invitation.getEmail());
    }

    /**
     * Приглашение, на которое этот человек вправе ответить: позванный по нику
     * отвечает своей учётной записью, позванный письмом — токеном из ссылки.
     * Чужое приглашение не находится вовсе, а не запрещается: так по
     * идентификатору нельзя узнать, кого куда звали.
     */
    private GameInvitation pendingAddressedTo(UUID playerId, UUID invitationId, UUID token) {
        GameInvitation invitation = repository.findById(invitationId)
                .orElseThrow(InvitationNotFoundException::new);
        boolean byToken = token != null && token.equals(invitation.getToken());
        boolean byPlayer = playerId != null && playerId.equals(invitation.getPlayerId());

        if (!byToken && !byPlayer) {
            throw new InvitationNotFoundException();
        }
        if (!invitation.isPending()) {
            throw new InvalidInvitationException(switch (invitation.getStatus()) {
                case ACCEPTED -> "Приглашение уже принято";
                case DECLINED -> "От приглашения уже отказались";
                default -> "Мастер отозвал приглашение";
            });
        }

        return invitation;
    }

    /**
     * Игрока сайта зовут, если он ещё не в игре, его приглашение не ждёт
     * ответа и он не отказывался от приглашения в эту игру: отказ окончателен,
     * чтобы приглашениями нельзя было донимать игрока. Сам подать заявку
     * отказавшийся по-прежнему может.
     */
    private void requireInvitablePlayer(Game game, UUID playerId) {
        if (game.getMasterId().equals(playerId)) {
            throw new InvalidInvitationException("Себя в свою игру не зовут");
        }
        if (registrationRepository.existsByGameIdAndPlayerIdAndStatusNot(
                game.getId(), playerId, RegistrationStatus.REJECTED)) {
            throw new InvalidInvitationException("Этот игрок уже подал заявку или участвует в игре");
        }
        if (repository.existsByGameIdAndPlayerIdAndStatus(game.getId(), playerId, InvitationStatus.PENDING)) {
            throw new InvalidInvitationException("Этого игрока уже позвали, он ещё не ответил");
        }
        if (repository.existsByGameIdAndPlayerIdAndStatus(game.getId(), playerId, InvitationStatus.DECLINED)) {
            throw declinedPlayer();
        }
    }

    /**
     * Отказ действует на человека, а не на способ, которым его звали: игрок
     * мог отклонить письмо по ссылке, не входя на сайт, и тогда приглашение
     * знает только адрес. Поэтому владельца ника сверяем с адресами, с
     * которых отказались, а адрес — с отказавшимися игроками. Сверку делает
     * auth-service: почта пользователей сюда не приходит. В неё ходим, только
     * если в игре вообще был такой отказ.
     */
    private void requireNotDeclinedUnderOtherAddress(UUID gameId, Set<UUID> playerIds, Set<String> emails) {
        if (!playerIds.isEmpty()) {
            List<String> declinedEmails = repository.findDeclinedEmails(gameId);

            if (!declinedEmails.isEmpty()) {
                for (UUID playerId : playerIds) {
                    if (accountClient.anyEmailMatches(List.of(playerId), declinedEmails)) {
                        throw declinedPlayer();
                    }
                }
            }
        }
        if (!emails.isEmpty()) {
            List<UUID> declinedPlayerIds = repository.findDeclinedPlayerIds(gameId);

            if (!declinedPlayerIds.isEmpty()) {
                for (String email : emails) {
                    if (accountClient.anyEmailMatches(declinedPlayerIds, List.of(email))) {
                        throw declinedEmail(email);
                    }
                }
            }
        }
    }

    private static InvalidInvitationException declinedPlayer() {
        return new InvalidInvitationException("Игрок отказался от приглашения в эту игру — позвать снова нельзя");
    }

    private static InvalidInvitationException declinedEmail(String email) {
        return new InvalidInvitationException(
                "С %s от приглашения в эту игру уже отказались — позвать снова нельзя".formatted(email));
    }

    private Game ownGameForUpdate(UUID masterId, UUID gameId) {
        Game game = gameRepository.findByIdForUpdate(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireMaster(game, masterId);

        return game;
    }

    private static void requireMaster(Game game, UUID masterId) {
        if (!game.getMasterId().equals(masterId)) {
            throw new SessionRegistrationAccessDeniedException("Это чужая игра");
        }
    }

    /** Адреса без повторов и регистра: один человек — одно приглашение. */
    private static Set<String> normalizeEmails(List<String> emails) {
        Set<String> normalized = new LinkedHashSet<>();

        if (emails != null) {
            emails.stream()
                    .filter(Objects::nonNull)
                    .map(email -> email.strip().toLowerCase(Locale.ROOT))
                    .filter(email -> !email.isEmpty())
                    .forEach(normalized::add);
        }

        return normalized;
    }

    private static UUID privateInviteCode(Game game) {
        return game.getVisibility() == GameVisibility.PUBLIC ? null : game.getInviteCode();
    }

    private static ReceivedInvitationResponse toReceived(GameInvitation invitation, Game game) {
        return new ReceivedInvitationResponse(
                invitation.getId(),
                game.getId(),
                game.getTitle(),
                game.getMasterId(),
                invitation.isPending() ? privateInviteCode(game) : null,
                invitation.getStatus(),
                invitation.getEmail() != null,
                invitation.getCreatedAt());
    }

    private static GameInvitationResponse toResponse(GameInvitation invitation) {
        return new GameInvitationResponse(
                invitation.getId(),
                invitation.getGameId(),
                invitation.getPlayerId(),
                invitation.getEmail(),
                invitation.getStatus(),
                invitation.getCreatedAt(),
                invitation.getRespondedAt());
    }
}
