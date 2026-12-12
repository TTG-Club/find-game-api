package club.ttg.findgame.registration;

import club.ttg.findgame.game.ContactMessenger;
import club.ttg.findgame.game.Game;
import club.ttg.findgame.finance.GameFinanceService;
import club.ttg.findgame.game.GameNotFoundException;
import club.ttg.findgame.game.GameRepository;
import club.ttg.findgame.game.GameStatus;
import club.ttg.findgame.game.GameVisibility;
import club.ttg.findgame.invitation.GameInvitation;
import club.ttg.findgame.invitation.GameInvitationRepository;
import club.ttg.findgame.invitation.InvitationStatus;
import club.ttg.findgame.notification.NotificationService;
import club.ttg.findgame.notification.NotificationType;
import club.ttg.findgame.profile.UserProfile;
import club.ttg.findgame.profile.UserProfileRepository;
import club.ttg.findgame.registration.api.CreateGameRegistrationRequest;
import club.ttg.findgame.registration.api.GameRegistrationResponse;
import club.ttg.findgame.registration.api.GameParticipantResponse;
import club.ttg.findgame.registration.api.GameParticipantSessionResponse;
import club.ttg.findgame.registration.api.ReviewGameRegistrationRequest;
import club.ttg.findgame.session.GameSession;
import club.ttg.findgame.session.GameSessionRepository;
import club.ttg.findgame.session.GameSessionStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.time.Instant;

/**
 * Заявки в игру.
 *
 * Игрок записывается в игру целиком, а не в каждую сессию: принятый входит в
 * состав и попадает во все запланированные встречи, включая созданные позже.
 * Участие в сессии заводит сервис — оно хранит присутствие и оплату.
 */
@Service
public class GameRegistrationService {

    private final GameRepository gameRepository;
    private final GameSessionRepository sessionRepository;
    private final GameRegistrationRepository registrationRepository;
    private final SessionRegistrationRepository participantRepository;
    private final UserProfileRepository userProfileRepository;
    private final NotificationService notificationService;
    private final GameFinanceService financeService;
    private final GameInvitationRepository invitationRepository;

    public GameRegistrationService(
            GameRepository gameRepository,
            GameSessionRepository sessionRepository,
            GameRegistrationRepository registrationRepository,
            SessionRegistrationRepository participantRepository,
            UserProfileRepository userProfileRepository,
            NotificationService notificationService,
            GameFinanceService financeService,
            GameInvitationRepository invitationRepository
    ) {
        this.gameRepository = gameRepository;
        this.sessionRepository = sessionRepository;
        this.registrationRepository = registrationRepository;
        this.participantRepository = participantRepository;
        this.userProfileRepository = userProfileRepository;
        this.notificationService = notificationService;
        this.financeService = financeService;
        this.invitationRepository = invitationRepository;
    }

    /**
     * Подаёт заявку в игру.
     *
     * @param playerId Игрок из токена.
     * @param gameId Игра.
     * @param inviteCode Код приглашения из адреса страницы; нужен приватной игре.
     * @param request Как игрок представил персонажа.
     * @return Поданная заявка.
     */
    @Transactional
    public GameRegistrationResponse register(
            UUID playerId,
            UUID gameId,
            UUID inviteCode,
            CreateGameRegistrationRequest request
    ) {
        Game game = gameRepository.findByIdAndDeletedAtIsNull(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireVisible(game, inviteCode, playerId);

        if (game.getMasterId().equals(playerId)) {
            throw new InvalidSessionRegistrationException(
                    "Мастер не может подать заявку в собственную игру");
        }
        if (registrationRepository.findByGameIdAndPlayerId(gameId, playerId).isPresent()) {
            throw new InvalidSessionRegistrationException("Игрок уже подал заявку в эту игру");
        }
        // Место под позванного уже держит приглашение: вторая заявка заняла
        // бы ещё одно.
        if (invitationRepository.existsByGameIdAndPlayerIdAndStatus(
                gameId, playerId, InvitationStatus.PENDING)) {
            throw new InvalidSessionRegistrationException(
                    "Мастер уже пригласил вас: примите или отклоните приглашение");
        }
        if (game.getStatus() != GameStatus.OPEN) {
            throw new InvalidSessionRegistrationException("Игра закрыта: заявки в неё больше не принимаются");
        }
        if (game.isRecruitmentClosed()) {
            throw new InvalidSessionRegistrationException("Мастер закрыл набор в эту игру");
        }
        // Место занимает и ещё не разобранная заявка, и неотвеченное
        // приглашение: в каталоге такой стол уже полон, и подать в него в
        // обход поиска тоже нельзя.
        if (takenSeats(gameId) >= game.getMaxPlayers()) {
            throw new InvalidSessionRegistrationException("Свободных мест в игре нет");
        }
        if (game.isRequiresCompletePlayerProfile()
                && userProfileRepository.findById(playerId)
                .filter(UserProfile::hasCompletePlayerProfile)
                .isEmpty()) {
            throw new InvalidSessionRegistrationException(
                    "Чтобы подать заявку, заполните игровой профиль игрока");
        }
        Map<ContactMessenger, String> contacts = resolveContacts(game, request.contacts());

        GameRegistration registration = new GameRegistration();
        registration.setGameId(gameId);
        registration.setPlayerId(playerId);
        registration.setCharacterSheetUrl(request.characterSheetUrl());
        registration.setCharacterName(request.characterName());
        registration.setContacts(contacts);
        registration.setStatus(RegistrationStatus.PENDING);

        GameRegistration saved;

        try {
            saved = registrationRepository.saveAndFlush(registration);
        } catch (DataIntegrityViolationException exception) {
            throw new InvalidSessionRegistrationException("Игрок уже подал заявку в эту игру");
        }

        notificationService.notifyUser(
                game.getMasterId(), playerId, NotificationType.REGISTRATION_SUBMITTED,
                game.getId(), game.getTitle(), null, null);

        return toResponse(saved);
    }

    /**
     * Отзывает собственную заявку. Отозванная удаляется, а не помечается:
     * отказ мастера и передумавший игрок — разные вещи, и на отклонённую
     * заявку подать повторно уже нельзя, а на отозванную — можно.
     *
     * Выход принятого игрока убирает его из незавершённых встреч,
     * сохраняя историю сыгранных и отменённых сессий.
     *
     * @param playerId Игрок из токена.
     * @param gameId Игра.
     */
    @Transactional
    public void withdraw(UUID playerId, UUID gameId) {
        Game game = gameRepository.findByIdForUpdate(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        GameRegistration registration = registrationRepository
                .findByGameIdAndPlayerId(gameId, playerId)
                .orElseThrow(() -> new SessionRegistrationNotFoundException(gameId));

        if (registration.getStatus() == RegistrationStatus.APPROVED) {
            removeFromOpenSessions(gameId, playerId, playerId);
        }

        registrationRepository.delete(registration);

        // Ушедшего игрока мастер иначе не заметит: заявка удаляется, и место
        // в составе освобождается молча — вплоть до пустого стола к встрече.
        notificationService.notifyUser(
                game.getMasterId(), playerId, NotificationType.REGISTRATION_WITHDRAWN,
                game.getId(), game.getTitle(), null, null);
    }

    /**
     * Решение мастера по заявке.
     *
     * Принятый игрок сразу попадает во все запланированные сессии, а
     * исключённый уходит из всех незакрытых: в сыгранных и отменённых его
     * участие остаётся историей.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     * @param registrationId Заявка.
     * @param request Решение мастера.
     * @return Заявка после решения.
     */
    @Transactional
    public GameRegistrationResponse review(
            UUID masterId,
            UUID gameId,
            UUID registrationId,
            ReviewGameRegistrationRequest request
    ) {
        Game game = gameRepository.findByIdForUpdate(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireMaster(game, masterId);
        game.markActive(Instant.now());

        GameRegistration registration = registrationRepository
                .findByIdAndGameId(registrationId, gameId)
                .orElseThrow(() -> new SessionRegistrationNotFoundException(registrationId));

        // Прежний статус решает, чем стал отказ: по заявке новичка это отказ,
        // а по принятому игроку — исключение из состава.
        RegistrationStatus previousStatus = registration.getStatus();

        if (request.decision() == RegistrationDecision.APPROVE) {
            approve(game, registration);
        } else {
            reject(gameId, registration, request.reason());
        }

        GameRegistration saved = registrationRepository.save(registration);

        notificationService.notifyUser(
                saved.getPlayerId(), masterId, decisionNotification(previousStatus, saved.getStatus()),
                game.getId(), game.getTitle(), null, null);

        return toResponse(saved);
    }

    /**
     * Заявки игры глазами мастера.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     * @return Заявки в порядке подачи.
     */
    @Transactional(readOnly = true)
    public List<GameRegistrationResponse> findAllForMaster(UUID masterId, UUID gameId) {
        Game game = gameRepository.findByIdAndDeletedAtIsNull(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireMaster(game, masterId);

        return registrationRepository.findAllByGameIdOrderByCreatedAtAsc(gameId).stream()
                .map(GameRegistrationService::toResponse)
                .toList();
    }

    /** Показывает принятых участников только мастеру и текущему составу игры. */
    @Transactional(readOnly = true)
    public List<GameParticipantResponse> findParticipants(UUID userId, UUID gameId) {
        Game game = gameRepository.findByIdAndDeletedAtIsNull(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        boolean isParticipant = registrationRepository.findByGameIdAndPlayerId(gameId, userId)
                .filter(registration -> registration.getStatus() == RegistrationStatus.APPROVED)
                .isPresent();
        if (!game.getMasterId().equals(userId) && !isParticipant) {
            throw new SessionRegistrationAccessDeniedException("Состав доступен только участникам игры");
        }
        GameSession nextSession = sessionRepository.findUpcoming(
                List.of(gameId), GameSessionStatus.SCHEDULED, Instant.now()).stream()
                .filter(session -> session.getStartsAt() != null)
                .findFirst().orElse(null);
        Map<UUID, SessionRegistration> participations = nextSession == null ? Map.of()
                : participantRepository.findAllBySessionIdOrderByCreatedAtAsc(nextSession.getId()).stream()
                    .collect(Collectors.toMap(SessionRegistration::getPlayerId, Function.identity()));
        return registrationRepository.findAllByGameIdAndStatus(gameId, RegistrationStatus.APPROVED).stream()
                .map(registration -> new GameParticipantResponse(
                        registration.getPlayerId(), registration.getCharacterName(),
                        participantSession(nextSession, participations.get(registration.getPlayerId()))))
                .toList();
    }

    /** Отсутствие отметки отделяется от отсутствия запланированной сессии. */
    private static GameParticipantSessionResponse participantSession(
            GameSession session, SessionRegistration participation
    ) {
        if (session == null) return null;
        SessionAttendanceStatus attendance = participation == null || participation.getAttendanceStatus() == null
                ? SessionAttendanceStatus.UNMARKED : participation.getAttendanceStatus();
        return new GameParticipantSessionResponse(session.getId(), session.getStartsAt(),
                session.getEstimatedDurationMinutes(), attendance);
    }

    /**
     * Собственная заявка игрока.
     *
     * @param playerId Игрок из токена.
     * @param gameId Игра.
     * @param inviteCode Код приглашения из адреса страницы.
     * @return Заявка игрока или пустой результат, если он ещё не подавал заявку.
     */
    @Transactional(readOnly = true)
    public Optional<GameRegistrationResponse> findOwn(UUID playerId, UUID gameId, UUID inviteCode) {
        Game game = gameRepository.findByIdAndDeletedAtIsNull(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireVisible(game, inviteCode, playerId);

        return registrationRepository.findByGameIdAndPlayerId(gameId, playerId)
                .map(GameRegistrationService::toResponse);
    }

    /**
     * Сколько мест в игре занято: заявками, которые не отклонены, и
     * приглашениями, на которые ещё не ответили.
     *
     * @param gameId Игра.
     * @return Число занятых мест.
     */
    @Transactional(readOnly = true)
    public long takenSeats(UUID gameId) {
        return registrationRepository.countByGameIdAndStatusNot(gameId, RegistrationStatus.REJECTED)
                + invitationRepository.countByGameIdAndStatus(gameId, InvitationStatus.PENDING);
    }

    /**
     * Принимает в игру того, кто согласился на приглашение мастера.
     *
     * Позвал его сам мастер, поэтому заявка сразу принята: спрашивать мастера
     * второй раз о том, кого он только что звал, незачем. Место под игрока
     * держало приглашение; вызывающий закрывает его в той же транзакции.
     * Заявку, которую игрок подавал раньше, приглашение подхватывает, а не
     * дублирует: отказ мастера тем самым снимается.
     *
     * @param game Игра под блокировкой.
     * @param playerId Согласившийся игрок.
     * @param request Как игрок представил персонажа и как с ним связаться.
     * @return Принятая заявка.
     */
    @Transactional
    public GameRegistrationResponse joinByInvitation(
            Game game,
            UUID playerId,
            CreateGameRegistrationRequest request
    ) {
        if (game.getMasterId().equals(playerId)) {
            throw new InvalidSessionRegistrationException("Мастер не может принять приглашение в собственную игру");
        }
        if (game.getStatus() != GameStatus.OPEN) {
            throw new InvalidSessionRegistrationException("Игра закрыта: присоединиться к ней уже нельзя");
        }

        Map<ContactMessenger, String> contacts = resolveContacts(game, request.contacts());
        GameRegistration registration = registrationRepository
                .findByGameIdAndPlayerId(game.getId(), playerId)
                .orElseGet(GameRegistration::new);

        if (registration.getStatus() == RegistrationStatus.APPROVED) {
            throw new InvalidSessionRegistrationException("Вы уже участвуете в этой игре");
        }

        registration.setGameId(game.getId());
        registration.setPlayerId(playerId);
        registration.setCharacterSheetUrl(request.characterSheetUrl());
        registration.setCharacterName(request.characterName());
        registration.setContacts(contacts);
        approve(game, registration);

        return toResponse(registrationRepository.saveAndFlush(registration));
    }

    /**
     * Вводит игрока в состав по ссылке быстрого входа мастера.
     *
     * Ссылку мастер раздаёт сам, поэтому игрок сразу принят, а лист
     * персонажа и контакты не спрашиваются: при желании мастер уточнит их в
     * чате, откуда пришла ссылка. Пока мастер держит набор закрытым, ссылка
     * не работает. Место нужно свободное — кроме случаев,
     * когда его уже держат заявка или приглашение этого игрока. Отклонённую
     * мастером заявку ссылка не обходит. Повторный переход по ссылке игрока,
     * уже вошедшего в состав, ничего не меняет.
     *
     * @param playerId Игрок из токена.
     * @param gameId Игра.
     * @param joinCode Код из ссылки.
     * @return Принятая заявка.
     */
    @Transactional
    public GameRegistrationResponse joinByLink(UUID playerId, UUID gameId, UUID joinCode) {
        Game game = gameRepository.findByIdForUpdate(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));

        // Неверный код приватной игры не должен выдавать, что она есть.
        if (game.getJoinCode() == null || !game.getJoinCode().equals(joinCode)) {
            if (game.getVisibility() != GameVisibility.PUBLIC) {
                throw new GameNotFoundException(gameId);
            }
            throw new InvalidSessionRegistrationException(
                    "Ссылка для входа устарела: попросите у мастера новую");
        }
        if (game.getMasterId().equals(playerId)) {
            throw new InvalidSessionRegistrationException("Мастер не может войти в собственную игру по ссылке");
        }

        Optional<GameRegistration> existing = registrationRepository.findByGameIdAndPlayerId(gameId, playerId);

        if (existing.filter(registration -> registration.getStatus() == RegistrationStatus.APPROVED).isPresent()) {
            return toResponse(existing.get());
        }
        if (existing.filter(registration -> registration.getStatus() == RegistrationStatus.REJECTED).isPresent()) {
            throw new InvalidSessionRegistrationException(
                    "Мастер отклонил вашу заявку в эту игру: войти по ссылке нельзя");
        }
        if (game.getStatus() != GameStatus.OPEN) {
            throw new InvalidSessionRegistrationException("Игра закрыта: присоединиться к ней уже нельзя");
        }
        if (game.isRecruitmentClosed()) {
            throw new InvalidSessionRegistrationException("Мастер закрыл набор: войти по ссылке сейчас нельзя");
        }

        Optional<GameInvitation> invitation = invitationRepository.findFirstByGameIdAndPlayerIdAndStatus(
                gameId, playerId, InvitationStatus.PENDING);
        // Своё место у игрока уже есть, если его держит заявка или приглашение.
        boolean seatHeld = existing.isPresent() || invitation.isPresent();

        if (!seatHeld && takenSeats(gameId) >= game.getMaxPlayers()) {
            throw new InvalidSessionRegistrationException("Свободных мест в игре нет");
        }
        if (game.isRequiresCompletePlayerProfile()
                && userProfileRepository.findById(playerId)
                .filter(UserProfile::hasCompletePlayerProfile)
                .isEmpty()) {
            throw new InvalidSessionRegistrationException(
                    "Чтобы войти в игру, заполните игровой профиль игрока");
        }

        GameRegistration registration = existing.orElseGet(GameRegistration::new);
        registration.setGameId(gameId);
        registration.setPlayerId(playerId);
        approve(game, registration);

        GameRegistration saved;

        try {
            saved = registrationRepository.saveAndFlush(registration);
        } catch (DataIntegrityViolationException exception) {
            throw new InvalidSessionRegistrationException("Вы уже участвуете в этой игре");
        }

        invitation.ifPresent(pending -> {
            pending.close(InvitationStatus.ACCEPTED);
            invitationRepository.save(pending);
        });
        game.markActive(Instant.now());

        notificationService.notifyUser(
                game.getMasterId(), playerId, NotificationType.PLAYER_JOINED_BY_LINK,
                game.getId(), game.getTitle(), null, null);

        return toResponse(saved);
    }

    /**
     * Игроки, принятые в игру.
     *
     * @param gameId Игра.
     * @return Идентификаторы принятых игроков.
     */
    @Transactional(readOnly = true)
    public List<UUID> approvedPlayerIds(UUID gameId) {
        return registrationRepository
                .findAllByGameIdAndStatus(gameId, RegistrationStatus.APPROVED).stream()
                .map(GameRegistration::getPlayerId)
                .toList();
    }

    /** Повод уведомления по решению мастера: принято, отказано или исключён. */
    private static NotificationType decisionNotification(
            RegistrationStatus previousStatus,
            RegistrationStatus currentStatus
    ) {
        if (currentStatus == RegistrationStatus.APPROVED) {
            return NotificationType.REGISTRATION_APPROVED;
        }

        return previousStatus == RegistrationStatus.APPROVED
                ? NotificationType.PLAYER_REMOVED
                : NotificationType.REGISTRATION_REJECTED;
    }

    private void approve(Game game, GameRegistration registration) {
        boolean alreadyApproved = registration.getStatus() == RegistrationStatus.APPROVED;

        if (!alreadyApproved
                && registrationRepository.countByGameIdAndStatus(
                        game.getId(), RegistrationStatus.APPROVED) >= game.getMaxPlayers()) {
            throw new InvalidSessionRegistrationException(
                    "В игре достигнуто максимальное количество игроков");
        }

        registration.setStatus(RegistrationStatus.APPROVED);

        if (registration.getApprovedAt() == null) {
            registration.setApprovedAt(Instant.now());
        }

        // Прежний отказ снят — причина к принятой заявке уже не относится.
        registration.setRejectionReason(null);
        addToScheduledSessions(game.getId(), registration.getPlayerId());
    }

    private void reject(UUID gameId, GameRegistration registration, String reason) {
        registration.setStatus(RegistrationStatus.REJECTED);
        registration.setRejectionReason(blankToNull(reason));

        UUID masterId = gameRepository.findByIdForUpdate(gameId).orElseThrow(() -> new GameNotFoundException(gameId)).getMasterId();
        removeFromOpenSessions(gameId, registration.getPlayerId(), masterId);
    }

    /** Удаляет участие только в незавершённых встречах, не затрагивая историю. */
    private void removeFromOpenSessions(UUID gameId, UUID playerId, UUID actorId) {
        List<UUID> openSessions = sessionRepository
                .findAllByGameIdOrderByStartsAtAsc(gameId).stream()
                .filter(session -> session.getStatus() == GameSessionStatus.SCHEDULED
                        || session.getStatus() == GameSessionStatus.IN_PROGRESS)
                .map(GameSession::getId)
                .toList();

        if (!openSessions.isEmpty()) {
            financeService.release(gameId, playerId, openSessions, actorId);
            participantRepository.deleteBySessionIdInAndPlayerId(
                    openSessions, playerId);
        }
    }

    /** Заводит участие игрока во всех запланированных сессиях игры. */
    private void addToScheduledSessions(UUID gameId, UUID playerId) {
        List<SessionRegistration> participations = sessionRepository
                .findAllByGameIdOrderByStartsAtAsc(gameId).stream()
                .filter(session -> session.getStatus() == GameSessionStatus.SCHEDULED)
                .filter(session -> !participantRepository.existsBySessionIdAndPlayerId(
                        session.getId(), playerId))
                .map(session -> SessionRegistration.of(session.getId(), playerId))
                .toList();

        if (!participations.isEmpty()) {
            participantRepository.saveAll(participations);
        }
    }

    /** Пустая причина — это отсутствие причины, а не пустая строка в базе. */
    private static String blankToNull(String reason) {
        if (reason == null) {
            return null;
        }

        String trimmed = reason.strip();

        return trimmed.isEmpty() ? null : trimmed;
    }

    private void requireMaster(Game game, UUID masterId) {
        if (!game.getMasterId().equals(masterId)) {
            throw new SessionRegistrationAccessDeniedException("Это чужая игра");
        }
    }

    /**
     * Приватную игру видно по коду приглашения, а ещё тому, кого мастер позвал
     * лично: ссылку с кодом ему никто не присылал.
     */
    private void requireVisible(Game game, UUID inviteCode, UUID playerId) {
        if (game.getVisibility() == GameVisibility.PUBLIC) {
            return;
        }
        if (inviteCode != null && inviteCode.equals(game.getInviteCode())) {
            return;
        }
        if (playerId != null && invitationRepository.existsByGameIdAndPlayerIdAndStatus(
                game.getId(), playerId, InvitationStatus.PENDING)) {
            return;
        }
        throw new GameNotFoundException(game.getId());
    }

    /**
     * Контакты игрока для мастера. Принимаются только мессенджеры, выбранные
     * мастером в игре, и если они выбраны, хотя бы один должен быть заполнен:
     * иначе мастеру не через что связаться с игроком.
     */
    private static Map<ContactMessenger, String> resolveContacts(
            Game game, Map<ContactMessenger, String> requested
    ) {
        Set<ContactMessenger> allowed = game.getContactMessengers();
        Map<ContactMessenger, String> contacts = new EnumMap<>(ContactMessenger.class);

        if (requested != null) {
            requested.forEach((messenger, contact) -> {
                if (messenger != null && contact != null && !contact.isBlank()) {
                    contacts.put(messenger, contact.strip());
                }
            });
        }

        for (ContactMessenger messenger : contacts.keySet()) {
            if (!allowed.contains(messenger)) {
                throw new InvalidSessionRegistrationException(
                        "Мастер не просил указывать " + messenger.title());
            }
        }
        if (!allowed.isEmpty() && contacts.isEmpty()) {
            throw new InvalidSessionRegistrationException(
                    "Укажите хотя бы один мессенджер для связи: " + allowed.stream()
                            .sorted()
                            .map(ContactMessenger::title)
                            .collect(Collectors.joining(", ")));
        }
        return contacts;
    }

    private static GameRegistrationResponse toResponse(GameRegistration registration) {
        return new GameRegistrationResponse(
                registration.getId(),
                registration.getGameId(),
                registration.getPlayerId(),
                registration.getCharacterSheetUrl(),
                registration.getCharacterName(),
                registration.getStatus(),
                registration.getRejectionReason(),
                registration.getCreatedAt(),
                registration.getUpdatedAt(),
                registration.getContacts().isEmpty()
                        ? Map.of() : new EnumMap<>(registration.getContacts()));
    }
}
