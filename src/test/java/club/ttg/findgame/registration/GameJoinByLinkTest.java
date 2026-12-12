package club.ttg.findgame.registration;

import club.ttg.findgame.finance.GameFinanceService;
import club.ttg.findgame.game.Game;
import club.ttg.findgame.game.GameNotFoundException;
import club.ttg.findgame.game.GameRepository;
import club.ttg.findgame.game.GameStatus;
import club.ttg.findgame.game.GameVisibility;
import club.ttg.findgame.invitation.GameInvitation;
import club.ttg.findgame.invitation.GameInvitationRepository;
import club.ttg.findgame.invitation.InvitationStatus;
import club.ttg.findgame.notification.NotificationService;
import club.ttg.findgame.notification.NotificationType;
import club.ttg.findgame.profile.UserProfileRepository;
import club.ttg.findgame.registration.api.GameRegistrationResponse;
import club.ttg.findgame.session.GameSessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Ссылка быстрого входа: вошедший по ней игрок сразу принят на свободное
 * место, без листа персонажа и контактов.
 */
@ExtendWith(MockitoExtension.class)
class GameJoinByLinkTest {

    @Mock
    private GameRepository gameRepository;

    @Mock
    private GameSessionRepository sessionRepository;

    @Mock
    private GameRegistrationRepository registrationRepository;

    @Mock
    private SessionRegistrationRepository participantRepository;

    @Mock
    private UserProfileRepository userProfileRepository;

    @Mock
    private NotificationService notificationService;

    @Mock
    private GameInvitationRepository invitationRepository;

    private final UUID masterId = UUID.randomUUID();
    private final UUID gameId = UUID.randomUUID();
    private final UUID playerId = UUID.randomUUID();
    private final UUID joinCode = UUID.randomUUID();

    /** По верной ссылке игрок принят сразу, а мастер получает уведомление. */
    @Test
    void joinApprovesPlayerAndNotifiesMaster() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.empty());
        when(registrationRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        GameRegistrationResponse response = service().joinByLink(playerId, gameId, joinCode);

        assertThat(response.status()).isEqualTo(RegistrationStatus.APPROVED);
        ArgumentCaptor<GameRegistration> saved = ArgumentCaptor.forClass(GameRegistration.class);
        verify(registrationRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getCharacterSheetUrl()).isNull();
        assertThat(saved.getValue().getContacts()).isNullOrEmpty();
        verify(notificationService).notifyUser(masterId, playerId, NotificationType.PLAYER_JOINED_BY_LINK,
                gameId, "Проклятие Страда", null, null);
    }

    /** Мессенджеры, которые мастер просит в заявке, по ссылке не спрашиваются. */
    @Test
    void joinSkipsContactsRequiredByMaster() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        lenient().when(game.getContactMessengers()).thenReturn(
                java.util.Set.of(club.ttg.findgame.game.ContactMessenger.TELEGRAM));
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.empty());
        when(registrationRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service().joinByLink(playerId, gameId, joinCode).status())
                .isEqualTo(RegistrationStatus.APPROVED);
    }

    /** Мест нет — по ссылке не войти. */
    @Test
    void joinRejectedWhenNoFreeSeats() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.empty());
        when(registrationRepository.countByGameIdAndStatusNot(gameId, RegistrationStatus.REJECTED)).thenReturn(4L);
        when(invitationRepository.countByGameIdAndStatus(gameId, InvitationStatus.PENDING)).thenReturn(1L);

        assertThatThrownBy(() -> service().joinByLink(playerId, gameId, joinCode))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessageContaining("Свободных мест");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    /** Свою заявку на рассмотрении ссылка просто принимает: место она уже держит. */
    @Test
    void joinApprovesOwnPendingRegistrationEvenWhenFull() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        GameRegistration pending = registration(RegistrationStatus.PENDING);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.of(pending));
        when(registrationRepository.saveAndFlush(pending)).thenReturn(pending);

        assertThat(service().joinByLink(playerId, gameId, joinCode).status())
                .isEqualTo(RegistrationStatus.APPROVED);
        assertThat(pending.getId()).isNotNull();
    }

    /** Неотвеченное приглашение закрывается как принятое: место было его. */
    @Test
    void joinClosesOwnPendingInvitation() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        GameInvitation invitation = GameInvitation.forPlayer(gameId, playerId);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.empty());
        when(invitationRepository.findFirstByGameIdAndPlayerIdAndStatus(gameId, playerId, InvitationStatus.PENDING))
                .thenReturn(Optional.of(invitation));
        when(registrationRepository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        service().joinByLink(playerId, gameId, joinCode);

        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        verify(invitationRepository).save(invitation);
    }

    /** Уже принятый игрок, перейдя по ссылке снова, ничего не меняет. */
    @Test
    void joinIsIdempotentForApprovedPlayer() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.of(registration(RegistrationStatus.APPROVED)));

        assertThat(service().joinByLink(playerId, gameId, joinCode).status())
                .isEqualTo(RegistrationStatus.APPROVED);

        verify(registrationRepository, never()).saveAndFlush(any());
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any(), any(), any());
    }

    /** Пока набор закрыт, ссылка не пускает в игру. */
    @Test
    void joinRejectedWhenRecruitmentClosed() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        when(game.isRecruitmentClosed()).thenReturn(true);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().joinByLink(playerId, gameId, joinCode))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessageContaining("закрыл набор");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    /** Отклонённую мастером заявку ссылка не обходит. */
    @Test
    void joinDoesNotBypassRejection() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.of(registration(RegistrationStatus.REJECTED)));

        assertThatThrownBy(() -> service().joinByLink(playerId, gameId, joinCode))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessageContaining("отклонил");
    }

    /** Старая или выключенная ссылка не работает. */
    @Test
    void joinWithStaleCodeIsRejected() {
        Game game = game(GameVisibility.PUBLIC, null);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().joinByLink(playerId, gameId, joinCode))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessageContaining("устарела");
    }

    /** Неверный код приватной игры не выдаёт, что она существует. */
    @Test
    void joinPrivateGameWithWrongCodeIsNotFound() {
        Game game = game(GameVisibility.PRIVATE, UUID.randomUUID());
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().joinByLink(playerId, gameId, joinCode))
                .isInstanceOf(GameNotFoundException.class);
    }

    /** Новая ссылка заменяет прежнюю, чужой игре её не выпустить. */
    @Test
    void regenerateReplacesCodeOnlyForMaster() {
        Game game = game(GameVisibility.PUBLIC, joinCode);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        GameJoinLinkService linkService = new GameJoinLinkService(gameRepository);

        linkService.regenerate(masterId, gameId);

        ArgumentCaptor<UUID> code = ArgumentCaptor.forClass(UUID.class);
        verify(game).setJoinCode(code.capture());
        assertThat(code.getValue()).isNotNull().isNotEqualTo(joinCode);
        assertThatThrownBy(() -> linkService.regenerate(playerId, gameId))
                .isInstanceOf(SessionRegistrationAccessDeniedException.class);

        linkService.disable(masterId, gameId);
        verify(game).setJoinCode(null);
    }

    private GameRegistrationService service() {
        return new GameRegistrationService(
                gameRepository, sessionRepository, registrationRepository,
                participantRepository, userProfileRepository, notificationService,
                mock(GameFinanceService.class), invitationRepository);
    }

    private Game game(GameVisibility visibility, UUID code) {
        Game game = mock(Game.class);
        lenient().when(game.getId()).thenReturn(gameId);
        lenient().when(game.getMasterId()).thenReturn(masterId);
        lenient().when(game.getTitle()).thenReturn("Проклятие Страда");
        lenient().when(game.getVisibility()).thenReturn(visibility);
        lenient().when(game.getStatus()).thenReturn(GameStatus.OPEN);
        lenient().when(game.getMaxPlayers()).thenReturn(5);
        lenient().when(game.getJoinCode()).thenReturn(code);
        lenient().when(sessionRepository.findAllByGameIdOrderByStartsAtAsc(gameId)).thenReturn(List.of());

        return game;
    }

    private GameRegistration registration(RegistrationStatus status) {
        GameRegistration registration = new GameRegistration();
        registration.setId(UUID.randomUUID());
        registration.setGameId(gameId);
        registration.setPlayerId(playerId);
        registration.setStatus(status);

        return registration;
    }
}
