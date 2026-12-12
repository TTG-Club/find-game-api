package club.ttg.findgame.registration;

import club.ttg.findgame.game.ContactMessenger;
import club.ttg.findgame.game.Game;
import club.ttg.findgame.game.GameNotFoundException;
import club.ttg.findgame.game.GameRepository;
import club.ttg.findgame.game.GameStatus;
import club.ttg.findgame.game.GameVisibility;
import club.ttg.findgame.notification.NotificationService;
import club.ttg.findgame.notification.NotificationType;
import club.ttg.findgame.profile.UserProfile;
import club.ttg.findgame.profile.UserProfileRepository;
import club.ttg.findgame.registration.api.CreateGameRegistrationRequest;
import club.ttg.findgame.registration.api.GameRegistrationResponse;
import club.ttg.findgame.registration.api.ReviewGameRegistrationRequest;
import club.ttg.findgame.session.GameSession;
import club.ttg.findgame.session.GameSessionRepository;
import club.ttg.findgame.session.GameSessionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Заявка подаётся в игру, а не в сессию: принятый игрок входит в состав и
 * попадает во все запланированные встречи.
 */
@ExtendWith(MockitoExtension.class)
class GameRegistrationServiceTest {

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
    private club.ttg.findgame.invitation.GameInvitationRepository invitationRepository;

    /** До подачи заявки и после её отзыва чтение возвращает пустой результат. */
    @Test
    void missingOwnRegistrationIsEmpty() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.empty());

        assertThat(service().findOwn(playerId, gameId, null)).isEmpty();
    }

    /** Уже поданная заявка сохраняет свой статус и принадлежность игроку. */
    @ParameterizedTest
    @EnumSource(RegistrationStatus.class)
    void existingOwnRegistrationKeepsStatus(RegistrationStatus status) {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.of(registration(gameId, playerId, status)));

        assertThat(service().findOwn(playerId, gameId, null)).hasValueSatisfying(response -> {
            assertThat(response.playerId()).isEqualTo(playerId);
            assertThat(response.status()).isEqualTo(status);
        });
    }

    /** Удалённая или несуществующая игра по-прежнему недоступна. */
    @Test
    void missingGameDoesNotBecomeEmptyRegistration() {
        UUID gameId = UUID.randomUUID();
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().findOwn(UUID.randomUUID(), gameId, null))
                .isInstanceOf(GameNotFoundException.class);
        verifyNoInteractions(registrationRepository);
    }

    /** Код приглашения проверяется до поиска заявки, даже когда её нет. */
    @Test
    void privateGameRequiresValidInviteBeforeReadingOwnRegistration() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        UUID inviteCode = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(game.getVisibility()).thenReturn(GameVisibility.PRIVATE);
        when(game.getInviteCode()).thenReturn(inviteCode);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().findOwn(playerId, gameId, null))
                .isInstanceOf(GameNotFoundException.class);
        assertThatThrownBy(() -> service().findOwn(playerId, gameId, UUID.randomUUID()))
                .isInstanceOf(GameNotFoundException.class);
        verifyNoInteractions(registrationRepository);

        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.empty());
        assertThat(service().findOwn(playerId, gameId, inviteCode)).isEmpty();
    }

    @Test
    void playerAppliesToGameOnce() {
        UUID masterId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());
        when(registrationRepository.saveAndFlush(any(GameRegistration.class)))
                .thenAnswer(invocation -> {
                    GameRegistration saved = invocation.getArgument(0);
                    saved.prePersist();
                    return saved;
                });

        GameRegistrationResponse response = service().register(
                playerId, gameId, null,
                new CreateGameRegistrationRequest(null, "Тассельхоф Непоседа", null));

        assertThat(response.status()).isEqualTo(RegistrationStatus.PENDING);
        assertThat(response.characterName()).isEqualTo("Тассельхоф Непоседа");
        verify(notificationService).notifyUser(
                eq(masterId), eq(playerId), eq(NotificationType.REGISTRATION_SUBMITTED),
                eq(gameId), any(), eq(null), eq(null));
    }

    @Test
    void secondApplicationToSameGameIsRejected() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.of(registration(gameId, playerId, RegistrationStatus.PENDING)));

        assertThatThrownBy(() -> service().register(
                playerId, gameId, null, new CreateGameRegistrationRequest(null, null, null)))
                .isInstanceOf(InvalidSessionRegistrationException.class);

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @EnumSource(value = GameStatus.class, names = {"CLOSED", "CANCELLED"})
    void finishedGameDoesNotAcceptApplications(GameStatus status) {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(game.getStatus()).thenReturn(status);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().register(
                playerId, gameId, null, new CreateGameRegistrationRequest(null, null, null)))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessage("Игра закрыта: заявки в неё больше не принимаются");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    @Test
    void closedRecruitmentDoesNotAcceptApplications() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(game.isRecruitmentClosed()).thenReturn(true);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().register(
                playerId, gameId, null, new CreateGameRegistrationRequest(null, null, null)))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessage("Мастер закрыл набор в эту игру");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    @Test
    void fullTableDoesNotAcceptApplications() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());
        when(registrationRepository.countByGameIdAndStatusNot(gameId, RegistrationStatus.REJECTED))
                .thenReturn(5L);

        assertThatThrownBy(() -> service().register(
                playerId, gameId, null, new CreateGameRegistrationRequest(null, null, null)))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessage("Свободных мест в игре нет");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    @Test
    void applicationToRestrictedGameRequiresCompletePlayerProfile() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(game.isRequiresCompletePlayerProfile()).thenReturn(true);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());
        when(userProfileRepository.findById(playerId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().register(
                playerId, gameId, null, new CreateGameRegistrationRequest(null, null, null)))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessage("Чтобы подать заявку, заполните игровой профиль игрока");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    @Test
    void completePlayerProfileAllowsApplicationToRestrictedGame() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        UserProfile profile = mock(UserProfile.class);
        when(game.isRequiresCompletePlayerProfile()).thenReturn(true);
        when(profile.hasCompletePlayerProfile()).thenReturn(true);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());
        when(userProfileRepository.findById(playerId)).thenReturn(Optional.of(profile));
        when(registrationRepository.saveAndFlush(any(GameRegistration.class)))
                .thenAnswer(invocation -> {
                    GameRegistration saved = invocation.getArgument(0);
                    saved.prePersist();
                    return saved;
                });

        GameRegistrationResponse response = service().register(
                playerId, gameId, null, new CreateGameRegistrationRequest(null, "Лаэзель", null));

        assertThat(response.status()).isEqualTo(RegistrationStatus.PENDING);
    }

    /** Мастер выбрал мессенджеры: без контакта в одном из них ему не связаться с игроком. */
    @Test
    void applicationRequiresOneOfMasterMessengers() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(game.getContactMessengers())
                .thenReturn(Set.of(ContactMessenger.TELEGRAM, ContactMessenger.VK));
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().register(playerId, gameId, null,
                new CreateGameRegistrationRequest(null, null, Map.of(ContactMessenger.TELEGRAM, "  "))))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessage("Укажите хотя бы один мессенджер для связи: ВКонтакте, Telegram");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    /** Контакт в мессенджере, которого мастер не выбирал, ему ни к чему. */
    @Test
    void applicationRejectsMessengerMasterDidNotAskFor() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(game.getContactMessengers()).thenReturn(Set.of(ContactMessenger.TELEGRAM));
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().register(playerId, gameId, null,
                new CreateGameRegistrationRequest(null, null, Map.of(
                        ContactMessenger.TELEGRAM, "@tasslehoff",
                        ContactMessenger.DISCORD, "tasslehoff"))))
                .isInstanceOf(InvalidSessionRegistrationException.class)
                .hasMessage("Мастер не просил указывать Discord");

        verify(registrationRepository, never()).saveAndFlush(any());
    }

    @Test
    void applicationKeepsContactForMaster() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(game.getContactMessengers())
                .thenReturn(Set.of(ContactMessenger.TELEGRAM, ContactMessenger.MAX));
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.empty());
        when(registrationRepository.saveAndFlush(any(GameRegistration.class)))
                .thenAnswer(invocation -> {
                    GameRegistration saved = invocation.getArgument(0);
                    saved.prePersist();
                    return saved;
                });

        GameRegistrationResponse response = service().register(playerId, gameId, null,
                new CreateGameRegistrationRequest(null, null, Map.of(ContactMessenger.MAX, " tasslehoff ")));

        assertThat(response.contacts()).containsExactly(Map.entry(ContactMessenger.MAX, "tasslehoff"));
    }

    @Test
    void masterDoesNotApplyToOwnGame() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().register(
                masterId, gameId, null, new CreateGameRegistrationRequest(null, null, null)))
                .isInstanceOf(InvalidSessionRegistrationException.class);
    }

    @Test
    void approvedPlayerJoinsEveryScheduledSession() {
        UUID masterId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        UUID scheduledId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        when(game.getMaxPlayers()).thenReturn(5);
        GameRegistration registration = registration(gameId, playerId, RegistrationStatus.PENDING);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByIdAndGameId(registration.getId(), gameId))
                .thenReturn(Optional.of(registration));
        when(registrationRepository.countByGameIdAndStatus(gameId, RegistrationStatus.APPROVED))
                .thenReturn(0L);
        List<GameSession> sessions = List.of(
                session(scheduledId, GameSessionStatus.SCHEDULED),
                session(UUID.randomUUID(), GameSessionStatus.COMPLETED));
        when(sessionRepository.findAllByGameIdOrderByStartsAtAsc(gameId)).thenReturn(sessions);
        when(participantRepository.existsBySessionIdAndPlayerId(scheduledId, playerId))
                .thenReturn(false);
        when(registrationRepository.save(any(GameRegistration.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service().review(masterId, gameId, registration.getId(),
                new ReviewGameRegistrationRequest(RegistrationDecision.APPROVE, null));

        // Заявка подаётся в игру, поэтому принятый сразу попадает в её
        // запланированные встречи. Сыгранные состав задним числом не меняют.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Iterable<SessionRegistration>> captor =
                ArgumentCaptor.forClass(Iterable.class);
        verify(participantRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).singleElement().satisfies(participation -> {
            assertThat(participation.getSessionId()).isEqualTo(scheduledId);
            assertThat(participation.getPlayerId()).isEqualTo(playerId);
            assertThat(participation.getAttendanceStatus())
                    .isEqualTo(SessionAttendanceStatus.UNMARKED);
        });
    }

    @Test
    void gameDoesNotTakeMorePlayersThanSeats() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        when(game.getMaxPlayers()).thenReturn(3);
        GameRegistration registration =
                registration(gameId, UUID.randomUUID(), RegistrationStatus.PENDING);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByIdAndGameId(registration.getId(), gameId))
                .thenReturn(Optional.of(registration));
        when(registrationRepository.countByGameIdAndStatus(gameId, RegistrationStatus.APPROVED))
                .thenReturn(3L);

        assertThatThrownBy(() -> service().review(masterId, gameId, registration.getId(),
                new ReviewGameRegistrationRequest(RegistrationDecision.APPROVE, null)))
                .isInstanceOf(InvalidSessionRegistrationException.class);

        verify(participantRepository, never()).saveAll(any());
    }

    @Test
    void excludedPlayerLeavesEveryOpenSession() {
        UUID masterId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        UUID scheduledId = UUID.randomUUID();
        UUID inProgressId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        GameRegistration registration = registration(gameId, playerId, RegistrationStatus.APPROVED);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByIdAndGameId(registration.getId(), gameId))
                .thenReturn(Optional.of(registration));
        List<GameSession> sessions = List.of(
                session(scheduledId, GameSessionStatus.SCHEDULED),
                session(inProgressId, GameSessionStatus.IN_PROGRESS),
                session(UUID.randomUUID(), GameSessionStatus.COMPLETED),
                session(UUID.randomUUID(), GameSessionStatus.CANCELLED));
        when(sessionRepository.findAllByGameIdOrderByStartsAtAsc(gameId)).thenReturn(sessions);
        when(registrationRepository.save(any(GameRegistration.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service().review(masterId, gameId, registration.getId(),
                new ReviewGameRegistrationRequest(RegistrationDecision.REJECT, null));

        // Исключение убирает игрока из незакрытых встреч; в сыгранных и
        // отменённых его участие остаётся историей.
        verify(participantRepository).deleteBySessionIdInAndPlayerId(
                List.of(scheduledId, inProgressId), playerId);

        // Исключённому приходит не отказ по заявке: он уже был в составе.
        verify(notificationService).notifyUser(
                eq(playerId), eq(masterId), eq(NotificationType.PLAYER_REMOVED),
                eq(gameId), any(), eq(null), eq(null));
    }

    @Test
    void rejectedApplicantIsNotified() {
        UUID masterId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        GameRegistration registration = registration(gameId, playerId, RegistrationStatus.PENDING);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByIdAndGameId(registration.getId(), gameId))
                .thenReturn(Optional.of(registration));
        when(sessionRepository.findAllByGameIdOrderByStartsAtAsc(gameId)).thenReturn(List.of());
        when(registrationRepository.save(any(GameRegistration.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service().review(masterId, gameId, registration.getId(),
                new ReviewGameRegistrationRequest(RegistrationDecision.REJECT, "Состав собран"));

        verify(notificationService).notifyUser(
                eq(playerId), eq(masterId), eq(NotificationType.REGISTRATION_REJECTED),
                eq(gameId), any(), eq(null), eq(null));
    }

    @Test
    void rejectionKeepsMasterReasonAndApprovalClearsIt() {
        UUID masterId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        GameRegistration registration = registration(gameId, playerId, RegistrationStatus.PENDING);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(game.getMaxPlayers()).thenReturn(5);
        when(registrationRepository.findByIdAndGameId(registration.getId(), gameId))
                .thenReturn(Optional.of(registration));
        when(sessionRepository.findAllByGameIdOrderByStartsAtAsc(gameId)).thenReturn(List.of());
        when(registrationRepository.save(any(GameRegistration.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        GameRegistrationService service = service();

        GameRegistrationResponse rejected = service.review(masterId, gameId, registration.getId(),
                new ReviewGameRegistrationRequest(RegistrationDecision.REJECT, "  Состав собран  "));

        // Причина обрезается по краям: игроку показывают текст, а не отступы.
        assertThat(rejected.rejectionReason()).isEqualTo("Состав собран");

        when(registrationRepository.countByGameIdAndStatus(gameId, RegistrationStatus.APPROVED))
                .thenReturn(0L);

        GameRegistrationResponse approved = service.review(masterId, gameId, registration.getId(),
                new ReviewGameRegistrationRequest(RegistrationDecision.APPROVE, null));

        // Прежний отказ снят — причина к принятой заявке уже не относится.
        assertThat(approved.rejectionReason()).isNull();
    }

    @Test
    void blankRejectionReasonIsStoredAsNoReason() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(masterId, gameId);
        GameRegistration registration =
                registration(gameId, UUID.randomUUID(), RegistrationStatus.PENDING);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByIdAndGameId(registration.getId(), gameId))
                .thenReturn(Optional.of(registration));
        when(sessionRepository.findAllByGameIdOrderByStartsAtAsc(gameId)).thenReturn(List.of());
        when(registrationRepository.save(any(GameRegistration.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        GameRegistrationResponse rejected = service().review(masterId, gameId, registration.getId(),
                new ReviewGameRegistrationRequest(RegistrationDecision.REJECT, "   "));

        assertThat(rejected.rejectionReason()).isNull();
    }

    @Test
    void playerWithdrawsOwnPendingApplication() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        GameRegistration registration = registration(gameId, playerId, RegistrationStatus.PENDING);
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.of(registration));

        service().withdraw(playerId, gameId);

        // Отозванная удаляется, а не помечается: на отклонённую заявку игрок
        // повторно подать уже не сможет, а на отозванную — да.
        verify(registrationRepository).delete(registration);

        // Мастер иначе не узнает об уходе: заявка исчезает бесследно.
        verify(notificationService).notifyUser(
                eq(game.getMasterId()), eq(playerId),
                eq(NotificationType.REGISTRATION_WITHDRAWN),
                eq(gameId), any(), eq(null), eq(null));
    }

    @Test
    void approvedPlayerLeavesOnlyOpenSessions() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        UUID scheduledId = UUID.randomUUID();
        UUID activeId = UUID.randomUUID();
        List<GameSession> sessions = List.of(
                session(scheduledId, GameSessionStatus.SCHEDULED),
                session(activeId, GameSessionStatus.IN_PROGRESS),
                session(UUID.randomUUID(), GameSessionStatus.COMPLETED),
                session(UUID.randomUUID(), GameSessionStatus.CANCELLED));
        when(sessionRepository.findAllByGameIdOrderByStartsAtAsc(gameId)).thenReturn(sessions);
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.of(registration(gameId, playerId, RegistrationStatus.APPROVED)));

        service().withdraw(playerId, gameId);
        verify(participantRepository).deleteBySessionIdInAndPlayerId(List.of(scheduledId, activeId), playerId);
        verify(registrationRepository).delete(any());
    }

    @Test
    void approvedPlayerSeesOnlyApprovedParticipants() {
        UUID gameId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        GameRegistration own = registration(gameId, playerId, RegistrationStatus.APPROVED);
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.of(own));
        when(registrationRepository.findAllByGameIdAndStatus(gameId, RegistrationStatus.APPROVED))
                .thenReturn(List.of(own));

        assertThat(service().findParticipants(playerId, gameId)).hasSize(1)
                .first().extracting("playerId").isEqualTo(playerId);
    }

    @Test
    void pendingPlayerCannotReadParticipants() {
        UUID gameId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId))
                .thenReturn(Optional.of(registration(gameId, playerId, RegistrationStatus.PENDING)));
        assertThatThrownBy(() -> service().findParticipants(playerId, gameId))
                .isInstanceOf(SessionRegistrationAccessDeniedException.class);
        verify(registrationRepository, never()).findAllByGameIdAndStatus(any(), any());
    }

    @Test
    void participantsSeeNearestSessionAttendance() {
        UUID gameId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID otherPlayerId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        GameRegistration own = registration(gameId, playerId, RegistrationStatus.APPROVED);
        GameRegistration other = registration(gameId, otherPlayerId, RegistrationStatus.APPROVED);
        when(registrationRepository.findByGameIdAndPlayerId(gameId, playerId)).thenReturn(Optional.of(own));
        when(registrationRepository.findAllByGameIdAndStatus(gameId, RegistrationStatus.APPROVED)).thenReturn(List.of(own, other));
        GameSession nearest = session(sessionId, GameSessionStatus.SCHEDULED);
        when(nearest.getStartsAt()).thenReturn(java.time.Instant.parse("2099-01-01T18:00:00Z"));
        when(sessionRepository.findUpcoming(eq(List.of(gameId)), eq(GameSessionStatus.SCHEDULED), any())).thenReturn(List.of(nearest));
        SessionRegistration ownParticipation = SessionRegistration.of(sessionId, playerId);
        SessionRegistration otherParticipation = SessionRegistration.of(sessionId, otherPlayerId);
        otherParticipation.setAttendanceStatus(SessionAttendanceStatus.ATTENDING);
        when(participantRepository.findAllBySessionIdOrderByCreatedAtAsc(sessionId)).thenReturn(List.of(ownParticipation, otherParticipation));

        var participants = service().findParticipants(playerId, gameId);
        assertThat(participants.get(0).nextSession().attendanceStatus()).isEqualTo(SessionAttendanceStatus.UNMARKED);
        assertThat(participants.get(1).nextSession().attendanceStatus()).isEqualTo(SessionAttendanceStatus.ATTENDING);
        assertThat(participants.get(1).nextSession().id()).isEqualTo(sessionId);
    }

    @Test
    void strangerDoesNotReviewApplications() {
        UUID gameId = UUID.randomUUID();
        Game game = publicGame(UUID.randomUUID(), gameId);
        when(gameRepository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().review(
                UUID.randomUUID(), gameId, UUID.randomUUID(),
                new ReviewGameRegistrationRequest(RegistrationDecision.APPROVE, null)))
                .isInstanceOf(SessionRegistrationAccessDeniedException.class);

        verify(registrationRepository, never()).save(any());
    }

    @Test
    void privateGameIsInvisibleWithoutInviteCode() {
        UUID gameId = UUID.randomUUID();
        Game game = mock(Game.class);
        lenient().when(game.getId()).thenReturn(gameId);
        when(game.getVisibility()).thenReturn(GameVisibility.PRIVATE);
        lenient().when(game.getInviteCode()).thenReturn(UUID.randomUUID());
        when(gameRepository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().register(
                UUID.randomUUID(), gameId, null,
                new CreateGameRegistrationRequest(null, null, null)))
                .isInstanceOf(club.ttg.findgame.game.GameNotFoundException.class);
    }

    private GameRegistrationService service() {
        return new GameRegistrationService(
                gameRepository, sessionRepository, registrationRepository,
                participantRepository, userProfileRepository, notificationService,
                mock(club.ttg.findgame.finance.GameFinanceService.class), invitationRepository);
    }

    /** Публичная игра с заданным мастером. */
    private static Game publicGame(UUID masterId, UUID gameId) {
        Game game = mock(Game.class);
        lenient().when(game.getId()).thenReturn(gameId);
        lenient().when(game.getMasterId()).thenReturn(masterId);
        lenient().when(game.getTitle()).thenReturn("Проклятие Страда");
        lenient().when(game.getVisibility()).thenReturn(GameVisibility.PUBLIC);
        lenient().when(game.getStatus()).thenReturn(GameStatus.OPEN);
        lenient().when(game.getMaxPlayers()).thenReturn(5);

        return game;
    }

    /** Заявка игрока с заданным состоянием. */
    private static GameRegistration registration(
            UUID gameId,
            UUID playerId,
            RegistrationStatus status
    ) {
        GameRegistration registration = new GameRegistration();
        registration.setId(UUID.randomUUID());
        registration.setGameId(gameId);
        registration.setPlayerId(playerId);
        registration.setStatus(status);

        return registration;
    }

    /** Сессия игры с заданным состоянием. */
    private static GameSession session(UUID sessionId, GameSessionStatus status) {
        GameSession session = mock(GameSession.class);
        lenient().when(session.getId()).thenReturn(sessionId);
        lenient().when(session.getStatus()).thenReturn(status);

        return session;
    }
}
