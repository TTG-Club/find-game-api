package club.ttg.findgame.invitation;

import club.ttg.findgame.account.AccountStatusUnavailableException;
import club.ttg.findgame.account.AuthAccountClient;
import club.ttg.findgame.game.Game;
import club.ttg.findgame.game.GameRepository;
import club.ttg.findgame.game.GameStatus;
import club.ttg.findgame.game.GameVisibility;
import club.ttg.findgame.invitation.api.CreateGameInvitationsRequest;
import club.ttg.findgame.invitation.api.GameInvitationResponse;
import club.ttg.findgame.notification.NotificationService;
import club.ttg.findgame.notification.NotificationType;
import club.ttg.findgame.registration.GameRegistrationRepository;
import club.ttg.findgame.registration.GameRegistrationService;
import club.ttg.findgame.registration.RegistrationStatus;
import club.ttg.findgame.registration.SessionRegistrationAccessDeniedException;
import club.ttg.findgame.registration.api.CreateGameRegistrationRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Приглашения мастера: не больше свободных мест, неотвеченное держит место,
 * ответ приходит мастеру уведомлением.
 */
@ExtendWith(MockitoExtension.class)
class GameInvitationServiceTest {

    private static final CreateGameRegistrationRequest NO_DETAILS =
            new CreateGameRegistrationRequest(null, null, null);

    @Mock
    private GameInvitationRepository repository;

    @Mock
    private GameRepository gameRepository;

    @Mock
    private GameRegistrationRepository registrationRepository;

    @Mock
    private GameRegistrationService registrationService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private ApplicationEventPublisher events;

    @Mock
    private AuthAccountClient accountClient;

    private final UUID masterId = UUID.randomUUID();
    private final UUID gameId = UUID.randomUUID();

    /** Звать можно не больше, чем свободных мест: занятые считают и заявки, и приглашения. */
    @Test
    void inviteRejectsMoreThanFreeSeats() {
        Game game = game(GameVisibility.PUBLIC);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationService.takenSeats(gameId)).thenReturn(4L);

        assertThatThrownBy(() -> service().invite(masterId, gameId, new CreateGameInvitationsRequest(
                List.of("a@example.com"), List.of(UUID.randomUUID()))))
                .isInstanceOf(InvalidInvitationException.class)
                .hasMessageContaining("Свободных мест: 1");

        verify(repository, never()).saveAllAndFlush(anyList());
    }

    /** Игроку по нику приходит уведомление, на почту — письмо после фиксации. */
    @Test
    void inviteNotifiesPlayerAndRequestsMail() {
        Game game = game(GameVisibility.PRIVATE);
        UUID playerId = UUID.randomUUID();
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationService.takenSeats(gameId)).thenReturn(1L);
        when(repository.saveAllAndFlush(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        List<GameInvitationResponse> created = service().invite(masterId, gameId,
                new CreateGameInvitationsRequest(List.of(" Player@Example.com ", "player@example.com"),
                        List.of(playerId)));

        assertThat(created).hasSize(2);
        assertThat(created).extracting(GameInvitationResponse::email)
                .containsExactlyInAnyOrder(null, "player@example.com");
        verify(notificationService).notifyUser(playerId, masterId, NotificationType.GAME_INVITATION_RECEIVED,
                gameId, "Проклятие Страда", null, null);

        ArgumentCaptor<GameInvitationMailRequested> mail = ArgumentCaptor.forClass(GameInvitationMailRequested.class);
        verify(events).publishEvent(mail.capture());
        assertThat(mail.getValue().email()).isEqualTo("player@example.com");
        assertThat(mail.getValue().inviteCode()).isEqualTo(game.getInviteCode());
    }

    /** Того, кто уже в составе или ждёт решения по заявке, не зовут. */
    @Test
    void inviteRejectsPlayerWithActiveRegistration() {
        Game publicGame = game(GameVisibility.PUBLIC);
        UUID playerId = UUID.randomUUID();
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));
        when(registrationService.takenSeats(gameId)).thenReturn(0L);
        when(registrationRepository.existsByGameIdAndPlayerIdAndStatusNot(
                gameId, playerId, RegistrationStatus.REJECTED)).thenReturn(true);

        assertThatThrownBy(() -> service().invite(masterId, gameId,
                new CreateGameInvitationsRequest(null, List.of(playerId))))
                .isInstanceOf(InvalidInvitationException.class);
    }

    /** Отказавшегося игрока по нику повторно не зовут. */
    @Test
    void inviteRejectsPlayerWhoDeclined() {
        Game publicGame = game(GameVisibility.PUBLIC);
        UUID playerId = UUID.randomUUID();
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));
        when(registrationService.takenSeats(gameId)).thenReturn(0L);
        lenient().when(repository.existsByGameIdAndPlayerIdAndStatus(gameId, playerId, InvitationStatus.DECLINED))
                .thenReturn(true);

        assertThatThrownBy(() -> service().invite(masterId, gameId,
                new CreateGameInvitationsRequest(null, List.of(playerId))))
                .isInstanceOf(InvalidInvitationException.class)
                .hasMessageContaining("отказался");

        verify(repository, never()).saveAllAndFlush(anyList());
        verify(notificationService, never()).notifyUser(
                any(), any(), any(), any(), any(), any(), any());
    }

    /** На почту, с которой отказались, письмо повторно не шлют. */
    @Test
    void inviteRejectsEmailThatDeclined() {
        Game publicGame = game(GameVisibility.PUBLIC);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));
        when(registrationService.takenSeats(gameId)).thenReturn(0L);
        lenient().when(repository.existsByGameIdAndEmailAndStatus(
                gameId, "player@example.com", InvitationStatus.DECLINED))
                .thenReturn(true);

        assertThatThrownBy(() -> service().invite(masterId, gameId,
                new CreateGameInvitationsRequest(List.of("Player@Example.com"), null)))
                .isInstanceOf(InvalidInvitationException.class)
                .hasMessageContaining("отказались");

        verify(repository, never()).saveAllAndFlush(anyList());
        verify(events, never()).publishEvent(any());
    }

    /** Отклонил письмо, не входя на сайт, — по нику с этой почтой его тоже не зовут. */
    @Test
    void inviteRejectsPlayerWhoDeclinedByEmail() {
        Game publicGame = game(GameVisibility.PUBLIC);
        UUID playerId = UUID.randomUUID();
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));
        when(registrationService.takenSeats(gameId)).thenReturn(0L);
        when(repository.findDeclinedEmails(gameId)).thenReturn(List.of("player@example.com"));
        when(accountClient.anyEmailMatches(List.of(playerId), List.of("player@example.com"))).thenReturn(true);

        assertThatThrownBy(() -> service().invite(masterId, gameId,
                new CreateGameInvitationsRequest(null, List.of(playerId))))
                .isInstanceOf(InvalidInvitationException.class)
                .hasMessageContaining("отказался");

        verify(repository, never()).saveAllAndFlush(anyList());
    }

    /** Отказался по нику — на его почту письмо тоже не уйдёт. */
    @Test
    void inviteRejectsEmailOfPlayerWhoDeclined() {
        Game publicGame = game(GameVisibility.PUBLIC);
        UUID declinedPlayerId = UUID.randomUUID();
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));
        when(registrationService.takenSeats(gameId)).thenReturn(0L);
        when(repository.findDeclinedPlayerIds(gameId)).thenReturn(List.of(declinedPlayerId));
        when(accountClient.anyEmailMatches(List.of(declinedPlayerId), List.of("player@example.com")))
                .thenReturn(true);

        assertThatThrownBy(() -> service().invite(masterId, gameId,
                new CreateGameInvitationsRequest(List.of("player@example.com"), null)))
                .isInstanceOf(InvalidInvitationException.class)
                .hasMessageContaining("отказались");

        verify(events, never()).publishEvent(any());
    }

    /** Не удалось сверить почту — не зовём: лучше отказать мастеру, чем донимать игрока. */
    @Test
    void inviteFailsClosedWhenAccountCheckUnavailable() {
        Game publicGame = game(GameVisibility.PUBLIC);
        UUID playerId = UUID.randomUUID();
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));
        when(registrationService.takenSeats(gameId)).thenReturn(0L);
        when(repository.findDeclinedEmails(gameId)).thenReturn(List.of("player@example.com"));
        when(accountClient.anyEmailMatches(any(), any())).thenThrow(new AccountStatusUnavailableException());

        assertThatThrownBy(() -> service().invite(masterId, gameId,
                new CreateGameInvitationsRequest(null, List.of(playerId))))
                .isInstanceOf(AccountStatusUnavailableException.class);

        verify(repository, never()).saveAllAndFlush(anyList());
    }

    /** Звать в чужую игру нельзя. */
    @Test
    void inviteRequiresMaster() {
        Game publicGame = game(GameVisibility.PUBLIC);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));

        assertThatThrownBy(() -> service().invite(UUID.randomUUID(), gameId,
                new CreateGameInvitationsRequest(List.of("a@example.com"), null)))
                .isInstanceOf(SessionRegistrationAccessDeniedException.class);
    }

    /** Согласие по ссылке из письма закрепляет приглашение за игроком и вводит его в состав. */
    @Test
    void acceptByTokenJoinsGameAndNotifiesMaster() {
        Game game = game(GameVisibility.PUBLIC);
        UUID playerId = UUID.randomUUID();
        GameInvitation invitation = GameInvitation.forEmail(gameId, "player@example.com");
        UUID invitationId = UUID.randomUUID();
        invitation.setId(invitationId);
        when(repository.findById(invitationId)).thenReturn(Optional.of(invitation));
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        service().accept(playerId, invitationId, invitation.getToken(), NO_DETAILS);

        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        assertThat(invitation.getPlayerId()).isEqualTo(playerId);
        verify(registrationService).joinByInvitation(game, playerId, NO_DETAILS);
        verify(notificationService).notifyUser(masterId, playerId, NotificationType.GAME_INVITATION_ACCEPTED,
                gameId, "Проклятие Страда", null, null, "player@example.com");
    }

    /** Чужое приглашение без токена не находится вовсе. */
    @Test
    void acceptForeignInvitationIsNotFound() {
        GameInvitation invitation = GameInvitation.forPlayer(gameId, UUID.randomUUID());
        UUID invitationId = UUID.randomUUID();
        when(repository.findById(invitationId)).thenReturn(Optional.of(invitation));

        assertThatThrownBy(() -> service().accept(UUID.randomUUID(), invitationId, null, NO_DETAILS))
                .isInstanceOf(InvitationNotFoundException.class);
        verify(registrationService, never()).joinByInvitation(any(), any(), any());
    }

    /** Отказ без входа по токену освобождает место и уведомляет мастера. */
    @Test
    void anonymousDeclineByTokenNotifiesMaster() {
        Game publicGame = game(GameVisibility.PUBLIC);
        GameInvitation invitation = GameInvitation.forEmail(gameId, "player@example.com");
        UUID invitationId = UUID.randomUUID();
        when(repository.findById(invitationId)).thenReturn(Optional.of(invitation));
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));

        service().decline(null, invitationId, invitation.getToken());

        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.DECLINED);
        verify(notificationService).notifyUser(eq(masterId), isNull(), eq(NotificationType.GAME_INVITATION_DECLINED),
                eq(gameId), eq("Проклятие Страда"), isNull(), isNull(), eq("player@example.com"));
    }

    /** На закрытое приглашение второй раз не отвечают. */
    @Test
    void declineAnsweredInvitationIsRejected() {
        UUID playerId = UUID.randomUUID();
        GameInvitation invitation = GameInvitation.forPlayer(gameId, playerId);
        invitation.close(InvitationStatus.CANCELLED);
        UUID invitationId = UUID.randomUUID();
        when(repository.findById(invitationId)).thenReturn(Optional.of(invitation));

        assertThatThrownBy(() -> service().decline(playerId, invitationId, null))
                .isInstanceOf(InvalidInvitationException.class)
                .hasMessageContaining("отозвал");
    }

    /** Отозвать можно только неотвеченное приглашение. */
    @Test
    void cancelClosesPendingInvitation() {
        Game publicGame = game(GameVisibility.PUBLIC);
        GameInvitation invitation = GameInvitation.forEmail(gameId, "player@example.com");
        UUID invitationId = UUID.randomUUID();
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(publicGame));
        when(repository.findByIdAndGameId(invitationId, gameId)).thenReturn(Optional.of(invitation));

        service().cancel(masterId, gameId, invitationId);

        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.CANCELLED);
        assertThat(invitation.getRespondedAt()).isNotNull();
    }

    private GameInvitationService service() {
        return new GameInvitationService(
                repository, gameRepository, registrationRepository, registrationService,
                notificationService, events, accountClient);
    }

    private Game game(GameVisibility visibility) {
        Game game = mock(Game.class);
        UUID inviteCode = UUID.randomUUID();
        lenient().when(game.getId()).thenReturn(gameId);
        lenient().when(game.getMasterId()).thenReturn(masterId);
        lenient().when(game.getTitle()).thenReturn("Проклятие Страда");
        lenient().when(game.getVisibility()).thenReturn(visibility);
        lenient().when(game.getInviteCode()).thenReturn(inviteCode);
        lenient().when(game.getStatus()).thenReturn(GameStatus.OPEN);
        lenient().when(game.getMaxPlayers()).thenReturn(5);

        return game;
    }
}
