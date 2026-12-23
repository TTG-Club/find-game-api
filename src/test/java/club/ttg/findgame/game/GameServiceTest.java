package club.ttg.findgame.game;

import club.ttg.findgame.account.AuthAccountClient;
import club.ttg.findgame.account.UnverifiedEmailException;
import club.ttg.findgame.contact.ContactLinkChecker;
import club.ttg.findgame.follow.FollowService;
import club.ttg.findgame.game.api.CreateGameRequest;
import club.ttg.findgame.notification.NotificationService;
import club.ttg.findgame.notification.NotificationType;
import club.ttg.findgame.game.api.GameResponse;
import club.ttg.findgame.game.api.GameSchedule;
import club.ttg.findgame.game.api.GameSearchFilter;
import club.ttg.findgame.game.api.UpdateGameRequest;
import club.ttg.findgame.registration.GameSeatCount;
import club.ttg.findgame.registration.GameRegistrationRepository;
import club.ttg.findgame.registration.RegistrationStatus;
import club.ttg.findgame.session.GameSession;
import club.ttg.findgame.session.GameSessionStatus;
import club.ttg.findgame.session.GameSessionRepository;
import club.ttg.findgame.session.SessionPaymentType;
import club.ttg.findgame.subscription.SubscriptionStatusClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GameServiceTest {

    @Mock
    private club.ttg.findgame.invitation.GameInvitationRepository invitationRepository;

    @Mock
    private GameRepository repository;

    @Mock
    private GameSystemRepository gameSystemRepository;

    @Mock
    private GenreService genreService;

    @Mock
    private GameRaiseRepository raiseRepository;

    @Mock
    private SubscriptionStatusClient subscriptionStatusClient;

    @Mock
    private GameCreationLockService creationLockService;

    @Mock
    private GameSessionRepository sessionRepository;

    @Mock
    private GameRegistrationRepository registrationRepository;

    @Mock
    private FollowService followService;

    @Mock
    private AuthAccountClient authAccountClient;

    @Mock
    private NotificationService notificationService;

    @Mock
    private ContactLinkChecker contactLinkChecker;

    /** Токен запроса: им сервис спрашивает состояние учётной записи у auth-service. */
    private static final String ACCESS_TOKEN = "access-token";

    private final GameMapper mapper = Mappers.getMapper(GameMapper.class);

    @Test
    void keepActiveClearsAutoCancel() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setLastActivityAt(Instant.now().minus(31, java.time.temporal.ChronoUnit.DAYS));
        game.setAutoCancelAt(Instant.now().plus(2, java.time.temporal.ChronoUnit.DAYS));
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(repository.save(game)).thenReturn(game);

        GameResponse response = service().keepActive(masterId, gameId);

        assertThat(response.autoCancelAt()).isNull();
        assertThat(game.getAutoCancelAt()).isNull();
        assertThat(game.getLastActivityAt()).isAfter(Instant.now().minusSeconds(5));
    }

    @Test
    void keepActiveRejectsForeignGame() {
        UUID gameId = UUID.randomUUID();
        when(repository.findByIdForUpdate(gameId))
                .thenReturn(Optional.of(editableGame(gameId, UUID.randomUUID())));

        assertThatThrownBy(() -> service().keepActive(UUID.randomUUID(), gameId))
                .isInstanceOf(GameAccessDeniedException.class);
    }

    @Test
    void newGameStartsAtItsCreationPosition() {
        Game game = new Game();

        game.prePersist();

        assertThat(game.getListPositionAt()).isEqualTo(game.getCreatedAt());
    }

    @SuppressWarnings("unchecked")
    @Test
    void publicPageIncludesFirstUpcomingSessionWithoutPrivateData() {
        Game game = editableGame(UUID.randomUUID(), UUID.randomUUID());
        game.setInviteCode(UUID.randomUUID());
        game.setGameChatUrl("https://example.org/private-chat");
        game.setVirtualTableUrl("https://example.org/private-table");
        game.setOnlinePlatform(GameOnlinePlatform.FOUNDRY_VTT);
        GameSession nearest = mock(GameSession.class);
        when(nearest.getGameId()).thenReturn(game.getId());
        when(nearest.getId()).thenReturn(UUID.randomUUID());
        when(nearest.getStartsAt()).thenReturn(Instant.parse("2027-01-01T18:00:00Z"));
        GameSession later = mock(GameSession.class);
        when(later.getGameId()).thenReturn(game.getId());
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(game)));
        when(sessionRepository.findUpcoming(eq(List.of(game.getId())), eq(GameSessionStatus.SCHEDULED), any(Instant.class)))
                .thenReturn(List.of(nearest, later));

        GameResponse response = service().findPublic(GameSearchFilter.empty(), 0, 20, null).getContent().getFirst();

        assertThat(response.nextSession().id()).isEqualTo(nearest.getId());
        assertThat(response.inviteCode()).isNull();
        assertThat(response.gameChatUrl()).isNull();
        assertThat(response.virtualTableUrl()).isNull();
        assertThat(response.hasVirtualTable()).isTrue();
        assertThat(response.myRegistrationStatus()).isNull();
        assertThat(response.onlinePlatform()).isEqualTo(GameOnlinePlatform.FOUNDRY_VTT);
        verify(sessionRepository).findUpcoming(eq(List.of(game.getId())), eq(GameSessionStatus.SCHEDULED), any(Instant.class));
        verify(registrationRepository, never()).findAllByPlayerIdAndGameIdIn(any(), any());
    }

    @Test
    void personalRoleIsAppliedBeforePagination() {
        UUID userId = UUID.randomUUID();
        when(repository.findPersonal(eq(userId), any(), eq("PLAYER"), any(), any()))
                .thenReturn(Page.empty());

        service().findOwn(userId, Set.of(GameStatus.OPEN), 2, 5, GamePersonalRole.PLAYER);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findPersonal(eq(userId), eq(Set.of(GameStatus.OPEN)), eq("PLAYER"), any(), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(5);
        verify(repository, never()).findAllPersonalByStatus(any(), any(), any());
    }

    @Test
    void allRoleUsesCombinedPersonalQueryWithoutCancelledGames() {
        UUID userId = UUID.randomUUID();
        when(repository.findAllPersonalByStatus(eq(userId), any(), any()))
                .thenReturn(Page.empty());

        service().findOwn(userId, Set.of(), 0, 20, GamePersonalRole.ALL);

        verify(repository).findAllPersonalByStatus(eq(userId), eq(Set.of(GameStatus.DRAFT, GameStatus.OPEN,
                GameStatus.CLOSED)), any());
        verify(repository, never()).findPersonal(any(), any(), any(), any(), any());
    }

    @Test
    void moderatorHiddenFilterReturnsDeletedGamesOnlyToTheirMaster() {
        UUID masterId = UUID.randomUUID();
        Game game = editableGame(UUID.randomUUID(), masterId);
        Instant hiddenAt = Instant.parse("2026-09-11T10:00:00Z");
        game.setDeletedAt(hiddenAt);
        game.setDeletionReason("Нарушение правил");
        when(repository.findAllByMasterIdAndDeletedAtIsNotNullAndStatusIn(
                eq(masterId), any(), any())).thenReturn(new PageImpl<>(List.of(game)));

        GameResponse response = service().findOwn(
                masterId, Set.of(), 0, 20, GamePersonalRole.MASTER, true)
                .getContent().getFirst();

        assertThat(response.deletedAt()).isEqualTo(hiddenAt);
        assertThat(response.deletionReason()).isEqualTo("Нарушение правил");
        verify(repository).findAllByMasterIdAndDeletedAtIsNotNullAndStatusIn(
                eq(masterId), eq(Set.of(GameStatus.DRAFT, GameStatus.OPEN,
                        GameStatus.CLOSED, GameStatus.CANCELLED)), any());
        verify(repository, never()).findPersonal(any(), any(), any(), any(), any());
    }

    @Test
    void createsPrivateGameAndReturnsInviteCode() {
        GameService service = service();
        UUID masterId = UUID.randomUUID();
        CreateGameRequest request = request(3, 5, GameVisibility.PRIVATE);
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));

        GameResponse response = service.create(masterId, "game-master", ACCESS_TOKEN, request);

        ArgumentCaptor<Game> captor = ArgumentCaptor.forClass(Game.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getMasterId()).isEqualTo(masterId);
        assertThat(response.virtualTableUrl()).isEqualTo("https://vtt.example.org/games/curse-of-strahd");
        assertThat(response.onlinePlatform()).isEqualTo(GameOnlinePlatform.VTTG);
        assertThat(response.genres()).containsExactly("Готическое фэнтези");
        assertThat(response.durationType()).isEqualTo(GameDurationType.CAMPAIGN);
        assertThat(response.costType()).isEqualTo(GameCostType.PAID);
        assertThat(response.minAge()).isEqualTo(18);
        assertThat(response.maxAge()).isEqualTo(99);
        assertThat(response.startingLevel()).isEqualTo(1);
        assertThat(response.crossplayAllowed()).isTrue();
        assertThat(response.status()).isEqualTo(GameStatus.OPEN);
        assertThat(response.allowedSources()).containsExactlyInAnyOrder(
                "Player's Handbook 2024", "Tasha's Cauldron of Everything");
        assertThat(response.inviteCode()).isNotNull();
    }

    @Test
    void rejectsGameWithUnknownSystem() {
        CreateGameRequest request = withSystem(
                request(3, 5, GameVisibility.PUBLIC), "UNKNOWN_SYSTEM");

        assertThatThrownBy(() -> service().create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                .isInstanceOf(GameSystemNotFoundException.class)
                .hasMessageContaining("UNKNOWN_SYSTEM");

        verify(repository, never()).save(any());
    }

    @Test
    void createsGameWithOwnSystemAndOwnGenre() {
        when(gameSystemRepository.existsById(GameSystem.HOMEBREW)).thenReturn(true);
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        CreateGameRequest request = withOwnSystemAndGenre(
                request(3, 5, GameVisibility.PUBLIC),
                GameSystem.HOMEBREW, "  Мир Тьмы по домашним правилам ", " Хоррор-комедия ");

        GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request);

        assertThat(response.system()).isEqualTo(GameSystem.HOMEBREW);
        assertThat(response.customSystem()).isEqualTo("Мир Тьмы по домашним правилам");
        assertThat(response.customGenre()).isEqualTo("Хоррор-комедия");
    }

    @Test
    void rejectsOwnSystemWithoutName() {
        when(gameSystemRepository.existsById(GameSystem.HOMEBREW)).thenReturn(true);
        CreateGameRequest request = withOwnSystemAndGenre(
                request(3, 5, GameVisibility.PUBLIC), GameSystem.HOMEBREW, "   ", null);

        // Без названия игроку не понять, во что играют.
        assertThatThrownBy(() -> service().create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                .isInstanceOf(InvalidGameDetailsException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void dropsOwnSystemNameForListedSystemAndBlankOwnGenre() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        CreateGameRequest request = withOwnSystemAndGenre(
                request(3, 5, GameVisibility.PUBLIC), "DND_2024", "Хоумбрю", "   ");

        GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request);

        assertThat(response.customSystem()).isNull();
        assertThat(response.customGenre()).isNull();
    }

    @Test
    void doesNotCreateGameForUnverifiedEmail() {
        GameService service = service();
        when(authAccountClient.isEmailVerified(ACCESS_TOKEN)).thenReturn(false);

        assertThatThrownBy(() -> service.create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request(3, 5, GameVisibility.PUBLIC)))
                .isInstanceOf(UnverifiedEmailException.class);

        verify(repository, never()).save(any(Game.class));
    }

    @Test
    void freeMasterDoesNotSeatMoreThanFivePlayers() {
        GameService service = service();

        assertThatThrownBy(() -> service.create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request(3, 6, GameVisibility.PUBLIC)))
                .isInstanceOf(InvalidPlayerCountException.class);

        verify(repository, never()).save(any(Game.class));
    }

    @Test
    void subscriberSeatsUpToFifteenPlayers() {
        GameService service = service();
        when(subscriptionStatusClient.status("game-master")).thenReturn(
                Optional.of(new SubscriptionStatusClient.SubscriptionStatus(true, true, null, null, "PREMIUM")));
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));

        GameResponse response = service.create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request(3, 15, GameVisibility.PUBLIC));

        assertThat(response.maxPlayers()).isEqualTo(15);
    }

    @Test
    void subscriberStillDoesNotSeatMoreThanFifteenPlayers() {
        GameService service = service();
        when(subscriptionStatusClient.status("game-master")).thenReturn(
                Optional.of(new SubscriptionStatusClient.SubscriptionStatus(true, true, null, null, "PREMIUM")));

        assertThatThrownBy(() -> service.create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request(3, 16, GameVisibility.PUBLIC)))
                .isInstanceOf(InvalidPlayerCountException.class);
    }

    @Test
    void freeMasterCannotKeepSecondUnfinishedGame() {
        GameService service = service();
        UUID masterId = UUID.randomUUID();
        when(repository.countByMasterIdAndStatusInAndDeletedAtIsNull(
                masterId, EnumSet.of(GameStatus.DRAFT, GameStatus.OPEN)))
                .thenReturn(1L);

        assertThatThrownBy(() -> service.create(
                masterId, "game-master", ACCESS_TOKEN, request(3, 5, GameVisibility.PUBLIC)))
                .isInstanceOf(ActiveGameLimitExceededException.class);

        verify(repository, never()).save(any(Game.class));
    }

    @Test
    void subscriberKeepsUpToTenUnfinishedGames() {
        GameService service = service();
        UUID masterId = UUID.randomUUID();
        when(subscriptionStatusClient.status("game-master")).thenReturn(
                Optional.of(new SubscriptionStatusClient.SubscriptionStatus(true, true, null, null, "PREMIUM")));
        when(repository.countByMasterIdAndStatusInAndDeletedAtIsNull(
                masterId, EnumSet.of(GameStatus.DRAFT, GameStatus.OPEN)))
                .thenReturn(9L);
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));

        GameResponse response = service.create(
                masterId, "game-master", ACCESS_TOKEN, request(3, 5, GameVisibility.PUBLIC));

        assertThat(response.maxPlayers()).isEqualTo(5);
    }

    @Test
    void subscriberCannotKeepEleventhUnfinishedGame() {
        GameService service = service();
        UUID masterId = UUID.randomUUID();
        when(subscriptionStatusClient.status("game-master")).thenReturn(
                Optional.of(new SubscriptionStatusClient.SubscriptionStatus(true, true, null, null, "PREMIUM")));
        when(repository.countByMasterIdAndStatusInAndDeletedAtIsNull(
                masterId, EnumSet.of(GameStatus.DRAFT, GameStatus.OPEN)))
                .thenReturn(10L);

        assertThatThrownBy(() -> service.create(
                masterId, "game-master", ACCESS_TOKEN, request(3, 5, GameVisibility.PUBLIC)))
                .isInstanceOf(ActiveGameLimitExceededException.class)
                .hasMessageContaining("10");

        verify(repository, never()).save(any(Game.class));
    }

    @Test
    void rejectsNewGameWithMissingContact() {
        GameService service = service();
        when(contactLinkChecker.isMissing("https://t.me/master")).thenReturn(true);

        assertThatThrownBy(() -> service.create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request(3, 5, GameVisibility.PUBLIC)))
                .isInstanceOf(InvalidGameDetailsException.class)
                .hasMessageContaining("Контакт мастера не найден");
        verify(repository, never()).save(any());
    }

    @Test
    void checksContactOnEditOnlyWhenItChanges() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        UpdateGameRequest request = updateRequest();
        Game game = editableGame(gameId, masterId);
        game.setCostType(request.costType());
        game.setMasterChatUrl("https://t.me/previous");
        GameService service = service();
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(contactLinkChecker.isMissing(request.masterChatUrl())).thenReturn(true);

        assertThatThrownBy(() -> service.update(masterId, "game-master", gameId, request))
                .isInstanceOf(InvalidGameDetailsException.class)
                .hasMessageContaining("Контакт мастера не найден");
        verify(repository, never()).save(any());

        // Тот же контакт правку не задерживает, даже если мессенджер его уже не находит.
        game.setMasterChatUrl(request.masterChatUrl());
        when(repository.save(game)).thenReturn(game);

        service.update(masterId, "game-master", gameId, request);

        verify(repository).save(game);
        verify(contactLinkChecker, times(1)).isMissing(any());
    }

    @Test
    void rejectsPlayersToStartGreaterThanMaximum() {
        GameService service = service();

        assertThatThrownBy(() -> service.create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request(6, 5, GameVisibility.PUBLIC)))
                .isInstanceOf(InvalidPlayerCountException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsCityForOnlineGame() {
        GameService service = service();
        CreateGameRequest source = request(3, 5, GameVisibility.PUBLIC);
        CreateGameRequest request = new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                "Кишинёв", source.venue(),
                source.playersToStart(), source.maxPlayers(), source.minAge(), source.maxAge(),
                source.startingLevel(), source.crossplayAllowed(), source.requiresCompletePlayerProfile(),
                source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                .isInstanceOf(InvalidGameDetailsException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsVenueForOnlineGame() {
        GameService service = service();
        CreateGameRequest source = request(3, 5, GameVisibility.PUBLIC);
        CreateGameRequest request = new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), "Клуб «Кубик», Пятницкая 12",
                source.playersToStart(), source.maxPlayers(), source.minAge(), source.maxAge(),
                source.startingLevel(), source.crossplayAllowed(), source.requiresCompletePlayerProfile(),
                source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());

        // Онлайн собирается по ссылке: адрес стола ему не нужен.
        assertThatThrownBy(() -> service.create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                .isInstanceOf(InvalidGameDetailsException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void softDeletesExistingGameWithoutPhysicalRemoval() {
        UUID moderatorId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        UUID masterId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        service().delete(moderatorId, gameId, "  Нарушение правил  ");

        verify(repository).save(game);
        verify(repository, never()).delete(any(Game.class));
        assertThat(game.getDeletedAt()).isNotNull();
        assertThat(game.getDeletionReason()).isEqualTo("Нарушение правил");
        verify(notificationService).notifyUser(
                masterId, moderatorId, NotificationType.GAME_HIDDEN_BY_MODERATOR,
                gameId, game.getTitle(), null, null, "Нарушение правил");
    }

    @Test
    void deleteReturnsNotFoundForMissingGame() {
        UUID gameId = UUID.randomUUID();
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().delete(UUID.randomUUID(), gameId, null))
                .isInstanceOf(GameNotFoundException.class);
        verify(repository, never()).save(any(Game.class));
    }

    @Test
    void moderatorRestoresHiddenOpenGameAndRecruitment() {
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, UUID.randomUUID());
        game.setDeletedAt(Instant.parse("2026-09-11T10:00:00Z"));
        game.setDeletionReason("Нарушение правил");
        game.setRecruitmentClosed(true);
        when(repository.findByIdIncludingDeletedForUpdate(gameId)).thenReturn(Optional.of(game));

        service().restore(gameId);

        assertThat(game.getDeletedAt()).isNull();
        assertThat(game.getDeletionReason()).isNull();
        assertThat(game.isRecruitmentClosed()).isFalse();
        verify(repository).save(game);
    }

    @Test
    void moderatorRestorePreservesFinishedGameLifecycle() {
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, UUID.randomUUID());
        game.setStatus(GameStatus.CLOSED);
        game.setDeletedAt(Instant.parse("2026-09-11T10:00:00Z"));
        game.setRecruitmentClosed(true);
        when(repository.findByIdIncludingDeletedForUpdate(gameId)).thenReturn(Optional.of(game));

        service().restore(gameId);

        assertThat(game.getStatus()).isEqualTo(GameStatus.CLOSED);
        assertThat(game.isRecruitmentClosed()).isTrue();
        assertThat(game.getDeletedAt()).isNull();
        verify(repository).save(game);
    }

    @Test
    void moderatorCannotRestoreVisibleGame() {
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, UUID.randomUUID());
        when(repository.findByIdIncludingDeletedForUpdate(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().restore(gameId))
                .isInstanceOf(InvalidGameDetailsException.class);

        verify(repository, never()).save(any(Game.class));
    }

    @Test
    void acceptsOnlyMinimumAge() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        CreateGameRequest request = withAges(request(3, 5, GameVisibility.PUBLIC), 18, null);

        GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request);

        assertThat(response.minAge()).isEqualTo(18);
        assertThat(response.maxAge()).isNull();
    }

    @Test
    void acceptsOnlyMaximumAge() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        CreateGameRequest request = withAges(request(3, 5, GameVisibility.PUBLIC), null, 30);

        GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request);

        assertThat(response.minAge()).isNull();
        assertThat(response.maxAge()).isEqualTo(30);
    }

    @Test
    void rejectsInvertedAgeRange() {
        CreateGameRequest request = withAges(request(3, 5, GameVisibility.PUBLIC), 30, 18);

        assertThatThrownBy(() -> service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                .isInstanceOf(InvalidGameDetailsException.class);
        verify(repository, never()).save(any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void sortsSearchResultsByLatestListPosition() {
        when(repository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        service().findPublic(GameSearchFilter.empty(), 2, 15, null);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(15);
        assertThat(pageable.getValue().getSort().getOrderFor("listPositionAt").getDirection())
                .isEqualTo(Sort.Direction.DESC);
        assertThat(pageable.getValue().getSort().getOrderFor("id").getDirection())
                .isEqualTo(Sort.Direction.DESC);
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchResultsCarrySeatsTakenInGame() {
        Game game = raisableGame(UUID.randomUUID(), Instant.now());
        game.setId(UUID.randomUUID());
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(game)));
        when(registrationRepository.countTakenSeatsByGame(
                List.of(game.getId()),
                RegistrationStatus.REJECTED,
                RegistrationStatus.APPROVED))
                .thenReturn(List.of(seatCount(game.getId(), 2, 2)));

        Page<GameResponse> found = service().findPublic(GameSearchFilter.empty(), 0, 20, null);

        // Игрок записывается в игру целиком, поэтому занятость считается по её
        // заявкам, а не по отдельной встрече.
        assertThat(found.getContent()).singleElement()
                .satisfies(response -> assertThat(response.takenSeats()).isEqualTo(2));
    }

    @SuppressWarnings("unchecked")
    @Test
    void gameWithoutRegistrationsReportsZeroSeatsTaken() {
        Game game = raisableGame(UUID.randomUUID(), Instant.now());
        game.setId(UUID.randomUUID());
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(game)));
        when(registrationRepository.countTakenSeatsByGame(
                List.of(game.getId()),
                RegistrationStatus.REJECTED,
                RegistrationStatus.APPROVED))
                .thenReturn(List.of());

        Page<GameResponse> found = service().findPublic(GameSearchFilter.empty(), 0, 20, null);

        // Игры без заявок в групповой выдаче нет вовсе — это ноль, а не пропуск.
        assertThat(found.getContent()).singleElement()
                .satisfies(response -> assertThat(response.takenSeats()).isZero());
    }

    @SuppressWarnings("unchecked")
    @Test
    void confirmedSeatsAreCountedApartFromPendingOnes() {
        Game game = raisableGame(UUID.randomUUID(), Instant.now());
        game.setId(UUID.randomUUID());
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(game)));
        when(registrationRepository.countTakenSeatsByGame(
                List.of(game.getId()),
                RegistrationStatus.REJECTED,
                RegistrationStatus.APPROVED))
                .thenReturn(List.of(seatCount(game.getId(), 3, 1)));

        Page<GameResponse> found = service().findPublic(GameSearchFilter.empty(), 0, 20, null);

        // Пока мастер разбирает заявку, игрок на место уже претендует, но
        // подтверждённым оно ещё не считается — поэтому чисел два.
        assertThat(found.getContent()).singleElement()
                .satisfies(response -> {
                    assertThat(response.takenSeats()).isEqualTo(3);
                    assertThat(response.approvedSeats()).isEqualTo(1);
                });
    }

    /** Строка группового подсчёта занятых и подтверждённых мест игры. */
    private static GameSeatCount seatCount(UUID gameId, long players, long approved) {
        return new GameSeatCount() {

            @Override
            public UUID getGameId() {
                return gameId;
            }

            @Override
            public long getPlayerCount() {
                return players;
            }

            @Override
            public long getApprovedCount() {
                return approved;
            }
        };
    }

    private GameService service() {
        // Почта подтверждена всюду, кроме теста самой проверки: иначе каждый
        // тест создания игры повторял бы одну и ту же заглушку.
        lenient().when(authAccountClient.isEmailVerified(ACCESS_TOKEN)).thenReturn(true);
        lenient().when(gameSystemRepository.existsById("DND_2024")).thenReturn(true);
        lenient().when(genreService.resolve(Set.of("Готическое фэнтези")))
                .thenReturn(Set.of(new Genre("Готическое фэнтези")));

        return new GameService(
                repository,
                gameSystemRepository,
                genreService,
                raiseRepository,
                mapper,
                subscriptionStatusClient,
                creationLockService,
                authAccountClient,
                sessionRepository,
                registrationRepository,
                followService,
                notificationService,
                invitationRepository,
                contactLinkChecker);
    }

    @Test
    void freeMasterRaisesGameOncePerDay() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = raisableGame(masterId, Instant.now().minus(2, ChronoUnit.HOURS));

        game.setId(gameId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(subscriptionStatusClient.status("game-master")).thenReturn(Optional.empty());
        when(raiseRepository.countByGameIdAndRaisedAtAfter(eq(gameId), any(Instant.class)))
                .thenReturn(1L);
        when(raiseRepository.findWindow(eq(gameId), any(Instant.class), any()))
                .thenReturn(List.of());

        // Норма на сутки исчерпана: без подписки поднятие одно.
        assertThatThrownBy(() -> service().raise(masterId, "game-master", gameId))
                .isInstanceOf(GameRaiseCooldownException.class);

        verify(raiseRepository, never()).save(any());
    }

    @Test
    void subscriberRaisesGameThreeTimesPerDay() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = raisableGame(masterId, Instant.now().minus(2, ChronoUnit.HOURS));

        game.setId(gameId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(subscriptionStatusClient.status("game-master")).thenReturn(
                Optional.of(new SubscriptionStatusClient.SubscriptionStatus(true, true, null, null, "PREMIUM")));
        when(raiseRepository.countByGameIdAndRaisedAtAfter(eq(gameId), any(Instant.class)))
                .thenReturn(2L);
        when(repository.save(game)).thenReturn(game);

        service().raise(masterId, "game-master", gameId);

        // Третье поднятие за сутки подписчику ещё положено.
        verify(raiseRepository).save(any(GameRaise.class));
    }

    @Test
    void spentRaiseQuotaFreesWhenOldestLeavesWindow() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = raisableGame(masterId, Instant.now().minus(2, ChronoUnit.HOURS));
        Instant oldest = Instant.now().minus(20, ChronoUnit.HOURS);
        GameRaise raise = new GameRaise();

        raise.setGameId(gameId);
        raise.setRaisedAt(oldest);
        raise.prePersist();

        game.setId(gameId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(subscriptionStatusClient.status("game-master")).thenReturn(Optional.empty());
        when(raiseRepository.countByGameIdAndRaisedAtAfter(eq(gameId), any(Instant.class)))
                .thenReturn(1L);
        when(raiseRepository.findWindow(eq(gameId), any(Instant.class), any()))
                .thenReturn(List.of(raise));

        assertThatThrownBy(() -> service().raise(masterId, "game-master", gameId))
                .isInstanceOf(GameRaiseCooldownException.class)
                .extracting(error -> ((GameRaiseCooldownException) error).getAvailableAt())
                .isEqualTo(oldest.plus(1, ChronoUnit.DAYS));
    }

    @Test
    void playerCountDoesNotDropBelowApproved() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);

        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(subscriptionStatusClient.status("game-master")).thenReturn(Optional.empty());
        when(registrationRepository.countByGameIdAndStatus(gameId, RegistrationStatus.APPROVED))
                .thenReturn(4L);

        // Четверо уже приняты: стол на троих их не вместит.
        assertThatThrownBy(() -> service().update(
                masterId, "game-master", gameId, playerCounts(3, 3)))
                .isInstanceOf(InvalidPlayerCountException.class);

        // И порог старта ниже принятых тоже бессмыслен: он давно пройден.
        assertThatThrownBy(() -> service().update(
                masterId, "game-master", gameId, playerCounts(2, 5)))
                .isInstanceOf(InvalidPlayerCountException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void maximumStaysAtLeastAsBigAsMinimum() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);

        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().update(
                masterId, "game-master", gameId, playerCounts(5, 3)))
                .isInstanceOf(InvalidPlayerCountException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void gameWithOpenSessionsCannotBeClosed() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(sessionRepository.existsByGameIdAndStatusIn(eq(gameId), any()))
                .thenReturn(true);

        assertThatThrownBy(() -> service().close(masterId, gameId))
                .isInstanceOf(GameHasOpenSessionsException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void gameWithoutOpenSessionsIsClosed() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(sessionRepository.existsByGameIdAndStatusIn(eq(gameId), any()))
                .thenReturn(false);

        service().close(masterId, gameId);

        assertThat(game.getStatus()).isEqualTo(GameStatus.CLOSED);
        verify(sessionRepository).existsByGameIdAndStatusIn(gameId,
                java.util.EnumSet.of(GameSessionStatus.SCHEDULED, GameSessionStatus.IN_PROGRESS));
    }

    @Test
    void gameWithOpenSessionsCanBeCancelled() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        service().cancel(masterId, gameId);

        assertThat(game.getStatus()).isEqualTo(GameStatus.CANCELLED);
        verify(sessionRepository, never()).existsByGameIdAndStatusIn(any(), any());
    }

    @Test
    void masterClosesRecruitmentWithFirstApprovedPlayer() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.countByGameIdAndStatus(gameId, RegistrationStatus.APPROVED))
                .thenReturn(1L);
        when(repository.save(game)).thenReturn(game);

        GameResponse response = service().closeRecruitment(masterId, gameId);

        assertThat(response.recruitmentClosed()).isTrue();
    }

    @Test
    void recruitmentDoesNotCloseWithoutApprovedPlayers() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.countByGameIdAndStatus(gameId, RegistrationStatus.APPROVED))
                .thenReturn(0L);

        // Объявление без единого игрока исчезло бы из поиска, ничего не собрав.
        assertThatThrownBy(() -> service().closeRecruitment(masterId, gameId))
                .isInstanceOf(InvalidGameDetailsException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void strangerDoesNotCloseRecruitment() {
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, UUID.randomUUID());
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));

        assertThatThrownBy(() -> service().closeRecruitment(UUID.randomUUID(), gameId))
                .isInstanceOf(GameAccessDeniedException.class);
    }

    @Test
    void masterOpensRecruitmentWhileSeatIsFree() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setRecruitmentClosed(true);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.countByGameIdAndStatusNot(gameId, RegistrationStatus.REJECTED))
                .thenReturn(4L);
        when(repository.save(game)).thenReturn(game);

        assertThat(service().openRecruitment(masterId, gameId).recruitmentClosed()).isFalse();
    }

    @Test
    void recruitmentDoesNotOpenWithoutFreeSeat() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setRecruitmentClosed(true);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.countByGameIdAndStatusNot(gameId, RegistrationStatus.REJECTED))
                .thenReturn(5L);

        // Полный стол закрыт и без отметки: звать в него некуда.
        assertThatThrownBy(() -> service().openRecruitment(masterId, gameId))
                .isInstanceOf(InvalidGameDetailsException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void masterSeesAllLinks() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = chattyGame(gameId, masterId);
        when(repository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));

        GameResponse response = service().get(masterId, gameId, null);

        assertThat(response.masterChatUrl()).isEqualTo("https://t.me/master");
        assertThat(response.gameChatUrl()).isEqualTo("https://t.me/+strahd-party");
        assertThat(response.virtualTableUrl()).isEqualTo("https://vtt.example.org/strahd");
    }

    @Test
    void moderatorSeesHiddenGameWithoutPrivateLinks() {
        UUID gameId = UUID.randomUUID();
        Game game = chattyGame(gameId, UUID.randomUUID());
        Instant hiddenAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        game.setDeletedAt(hiddenAt);
        game.setDeletionReason("Нарушение правил");
        game.setInviteCode(UUID.randomUUID());
        when(repository.findById(gameId)).thenReturn(Optional.of(game));

        GameResponse response = service().getForModeration(UUID.randomUUID(), gameId);

        assertThat(response.deletedAt()).isEqualTo(hiddenAt);
        assertThat(response.deletionReason()).isEqualTo("Нарушение правил");
        assertThat(response.inviteCode()).isNull();
        assertThat(response.gameChatUrl()).isNull();
        assertThat(response.virtualTableUrl()).isNull();
        verify(repository, never()).findByIdAndDeletedAtIsNull(gameId);
    }

    @Test
    void approvedPlayerSeesMemberLinks() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = chattyGame(gameId, UUID.randomUUID());
        when(repository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.existsByGameIdAndPlayerIdAndStatus(
                gameId, playerId, RegistrationStatus.APPROVED)).thenReturn(true);

        GameResponse response = service().get(playerId, gameId, null);

        assertThat(response.gameChatUrl()).isEqualTo("https://t.me/+strahd-party");
        assertThat(response.virtualTableUrl()).isEqualTo("https://vtt.example.org/strahd");
    }

    @Test
    void pendingPlayerDoesNotSeeMemberLinks() {
        UUID playerId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = chattyGame(gameId, UUID.randomUUID());
        when(repository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));
        when(registrationRepository.existsByGameIdAndPlayerIdAndStatus(
                gameId, playerId, RegistrationStatus.APPROVED)).thenReturn(false);

        GameResponse response = service().get(playerId, gameId, null);

        // Заявку ещё не разобрали: стол и разговор группы его пока не касаются,
        // а ссылку назад не отберёшь.
        assertThat(response.gameChatUrl()).isNull();
        assertThat(response.virtualTableUrl()).isNull();
        // Договариваться о заявке нужно всем, поэтому мастер остаётся на связи.
        assertThat(response.masterChatUrl()).isEqualTo("https://t.me/master");
    }

    @Test
    void strangerSeesOnlyMasterChatLink() {
        UUID gameId = UUID.randomUUID();
        Game game = chattyGame(gameId, UUID.randomUUID());
        when(repository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));

        GameResponse response = service().get(null, gameId, null);

        assertThat(response.gameChatUrl()).isNull();
        assertThat(response.virtualTableUrl()).isNull();
        // Сама ссылка скрыта, но о том, что стол есть, игрок знает заранее.
        assertThat(response.hasVirtualTable()).isTrue();
        assertThat(response.masterChatUrl()).isEqualTo("https://t.me/master");
    }

    @Test
    void gameWithoutVirtualTableSaysSo() {
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, UUID.randomUUID());
        when(repository.findByIdAndDeletedAtIsNull(gameId)).thenReturn(Optional.of(game));

        assertThat(service().get(null, gameId, null).hasVirtualTable()).isFalse();
    }

    /** Игра со ссылками на разговоры и на виртуальный стол. */
    private Game chattyGame(UUID gameId, UUID masterId) {
        Game game = editableGame(gameId, masterId);

        game.setMasterChatUrl("https://t.me/master");
        game.setGameChatUrl("https://t.me/+strahd-party");
        game.setVirtualTableUrl("https://vtt.example.org/strahd");

        return game;
    }

    /** Игра мастера в исходном состоянии — то, что правит редактирование. */
    private Game editableGame(UUID gameId, UUID masterId) {
        Game game = new Game();

        game.setId(gameId);
        game.setMasterId(masterId);
        game.setTitle("Проклятие Страда");
        game.setSystem("DND_2024");
        game.setDescription("Кампания");
        game.setRequirements("Требования");
        game.setType(GameType.ONLINE);
        game.setPlayersToStart(3);
        game.setMaxPlayers(5);
        game.setStartingLevel(1);
        game.setStatus(GameStatus.OPEN);
        game.setDurationType(GameDurationType.CAMPAIGN);
        game.setCostType(GameCostType.FREE);
        game.setVisibility(GameVisibility.PUBLIC);

        return game;
    }

    /** Тело правки с заданным составом: остальное совпадает с игрой. */
    private UpdateGameRequest playerCounts(int playersToStart, int maxPlayers) {
        UpdateGameRequest source = updateRequest();

        return new UpdateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(),
                playersToStart, maxPlayers, source.minAge(), source.maxAge(),
                source.startingLevel(), source.crossplayAllowed(), source.requiresCompletePlayerProfile(),
                source.durationType(),
                source.costType(), source.visibility(), source.onlinePlatform(),
                source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());
    }

    @Test
    void createsGamesWithSelectedPlatformOnlyForOnlineFormat() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        for (GameOnlinePlatform platform : GameOnlinePlatform.values()) {
            GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN,
                    request(3, 5, GameVisibility.PUBLIC, GameType.ONLINE, platform));
            assertThat(response.onlinePlatform()).isEqualTo(platform);
        }
        for (GameType type : List.of(GameType.OFFLINE, GameType.TEXT)) {
            GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN,
                    request(3, 5, GameVisibility.PUBLIC, type, GameOnlinePlatform.VTTG));
            assertThat(response.onlinePlatform()).isNull();
        }
    }

    @Test
    void createsGameWithCompletePlayerProfileRequirement() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        CreateGameRequest source = request(3, 5, GameVisibility.PUBLIC);
        CreateGameRequest request = new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                true, source.durationType(), source.costType(), source.visibility(), source.onlinePlatform(),
                source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());

        GameResponse response = service().create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request);

        assertThat(response.requiresCompletePlayerProfile()).isTrue();
    }

    @Test
    void createsPaidGameWithDefaultPrice() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));

        GameResponse response = service().create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request(3, 5, GameVisibility.PUBLIC));

        assertThat(response.priceAmount()).isEqualByComparingTo("1500.00");
        assertThat(response.priceCurrency()).isEqualTo("RUB");
        assertThat(response.paymentType()).isEqualTo(SessionPaymentType.PREPAYMENT);
    }

    @Test
    void paidGameCannotBeCreatedWithoutDefaultPrice() {
        CreateGameRequest request = withPrice(request(3, 5, GameVisibility.PUBLIC), null, null, null);

        // Без цены игрок не узнает, сколько стоит встреча, пока мастер её не назначит.
        assertThatThrownBy(() -> service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                .isInstanceOf(InvalidGameDetailsException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void freeGameCannotHaveDefaultPrice() {
        CreateGameRequest source = request(3, 5, GameVisibility.PUBLIC);
        CreateGameRequest request = new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), GameCostType.FREE,
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());

        assertThatThrownBy(() -> service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                .isInstanceOf(InvalidGameDetailsException.class);
    }

    @Test
    void legacyPaidGameStaysWithoutPriceWhenOldClientEditsIt() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setCostType(GameCostType.PAID);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(repository.save(game)).thenReturn(game);

        // Игра заведена до цены по умолчанию: правка без цены её не ломает,
        // и клиент по-прежнему показывает «Не указано».
        GameResponse response = service().update(
                masterId, "game-master", gameId, paidUpdate(null, null, null));

        assertThat(response.priceAmount()).isNull();
        assertThat(response.priceCurrency()).isNull();
        assertThat(response.paymentType()).isNull();
    }

    @Test
    void paidGameKeepsDefaultPriceWhenOldClientOmitsIt() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setCostType(GameCostType.PAID);
        game.setPriceAmount(new BigDecimal("1500.00"));
        game.setPriceCurrency("RUB");
        game.setPaymentType(SessionPaymentType.PREPAYMENT);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(repository.save(game)).thenReturn(game);

        GameResponse kept = service().update(masterId, "game-master", gameId, paidUpdate(null, null, null));
        assertThat(kept.priceAmount()).isEqualByComparingTo("1500.00");

        GameResponse changed = service().update(masterId, "game-master", gameId,
                paidUpdate(new BigDecimal("2000.00"), "RUB", SessionPaymentType.POSTPAYMENT));
        assertThat(changed.priceAmount()).isEqualByComparingTo("2000.00");
        assertThat(changed.paymentType()).isEqualTo(SessionPaymentType.POSTPAYMENT);
    }

    private CreateGameRequest withPrice(
            CreateGameRequest source, BigDecimal amount, String currency, SessionPaymentType paymentType) {
        return new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                amount, currency, paymentType, source.contactMessengers(), source.schedule());
    }

    /** Правка платной игры с заданной ценой: остальное совпадает с игрой. */
    private UpdateGameRequest paidUpdate(BigDecimal amount, String currency, SessionPaymentType paymentType) {
        UpdateGameRequest source = updateRequest();

        return new UpdateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), GameCostType.PAID,
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                amount, currency, paymentType, source.contactMessengers(), source.schedule());
    }

    @Test
    void createsGameWithSchedule() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        GameSchedule schedule = new GameSchedule(GameScheduleFrequency.WEEKLY,
                Set.of(DayOfWeek.SUNDAY, DayOfWeek.WEDNESDAY), LocalTime.of(19, 0));

        GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN,
                withSchedule(request(3, 5, GameVisibility.PUBLIC), schedule));

        assertThat(response.schedule().frequency()).isEqualTo(GameScheduleFrequency.WEEKLY);
        assertThat(response.schedule().daysOfWeek()).containsExactly(DayOfWeek.WEDNESDAY, DayOfWeek.SUNDAY);
        assertThat(response.schedule().timeOfDay()).isEqualTo(LocalTime.of(19, 0));
        assertThat(response.copyWithoutInviteCode().copyWithoutMemberLinks().withOverview(null, null).schedule())
                .isEqualTo(response.schedule());
    }

    @Test
    void createsGameWithoutSchedule() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));

        GameResponse response = service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN,
                request(3, 5, GameVisibility.PUBLIC));

        assertThat(response.schedule()).isNull();
    }

    @Test
    void rejectsContradictorySchedule() {
        List<GameSchedule> invalid = List.of(
                new GameSchedule(GameScheduleFrequency.DAILY, Set.of(DayOfWeek.MONDAY), null),
                new GameSchedule(GameScheduleFrequency.MONTHLY, Set.of(DayOfWeek.MONDAY), null),
                new GameSchedule(null, Set.of(DayOfWeek.MONDAY), null),
                new GameSchedule(null, null, LocalTime.of(19, 0)));

        for (GameSchedule schedule : invalid) {
            CreateGameRequest request = withSchedule(request(3, 5, GameVisibility.PUBLIC), schedule);
            assertThatThrownBy(() -> service().create(UUID.randomUUID(), "game-master", ACCESS_TOKEN, request))
                    .isInstanceOf(InvalidGameDetailsException.class);
        }
        verify(repository, never()).save(any());
    }

    @Test
    void updateKeepsReplacesAndClearsSchedule() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setScheduleFrequency(GameScheduleFrequency.WEEKLY);
        game.setScheduleDays(Set.of(DayOfWeek.SATURDAY));
        game.setScheduleTime(LocalTime.of(19, 0));
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(repository.save(game)).thenReturn(game);

        // Старый клиент о расписании не знает и стирать его не должен.
        GameResponse kept = service().update(masterId, "game-master", gameId, updateRequest());
        assertThat(kept.schedule().daysOfWeek()).containsExactly(DayOfWeek.SATURDAY);

        GameResponse monthly = service().update(masterId, "game-master", gameId,
                scheduleUpdate(new GameSchedule(GameScheduleFrequency.MONTHLY, null, null)));
        assertThat(monthly.schedule())
                .isEqualTo(new GameSchedule(GameScheduleFrequency.MONTHLY, Set.of(), null));

        GameResponse cleared = service().update(masterId, "game-master", gameId,
                scheduleUpdate(new GameSchedule(null, null, null)));
        assertThat(cleared.schedule()).isNull();
    }

    private CreateGameRequest withSchedule(CreateGameRequest source, GameSchedule schedule) {
        return new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(),
                source.contactMessengers(), schedule);
    }

    /** Правка с заданным расписанием: остальное совпадает с игрой. */
    private UpdateGameRequest scheduleUpdate(GameSchedule schedule) {
        UpdateGameRequest source = updateRequest();

        return new UpdateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(),
                source.contactMessengers(), schedule);
    }

    @Test
    void createsGameWithContactMessengers() {
        when(repository.save(any(Game.class))).thenAnswer(invocation -> invocation.getArgument(0));
        CreateGameRequest source = request(3, 5, GameVisibility.PUBLIC);
        CreateGameRequest request = new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(),
                Set.of(ContactMessenger.TELEGRAM, ContactMessenger.DISCORD), source.schedule());

        GameResponse response = service().create(
                UUID.randomUUID(), "game-master", ACCESS_TOKEN, request);

        assertThat(response.contactMessengers())
                .containsExactlyInAnyOrder(ContactMessenger.TELEGRAM, ContactMessenger.DISCORD);
    }

    @Test
    void updateFromOldClientPreservesContactMessengers() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setContactMessengers(Set.of(ContactMessenger.VK));
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(repository.save(game)).thenReturn(game);

        GameResponse response = service().update(
                masterId, "game-master", gameId, updateRequest());

        assertThat(response.contactMessengers()).containsExactly(ContactMessenger.VK);
    }

    @Test
    void updateFromOldClientPreservesCompletePlayerProfileRequirement() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        game.setRequiresCompletePlayerProfile(true);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(repository.save(game)).thenReturn(game);

        GameResponse response = service().update(
                masterId, "game-master", gameId, updateRequest());

        assertThat(response.requiresCompletePlayerProfile()).isTrue();
    }

    @Test
    void updatesPlatformPreservesOldClientChoiceAndClearsItOutsideOnline() {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();
        Game game = editableGame(gameId, masterId);
        when(repository.findByIdForUpdate(gameId)).thenReturn(Optional.of(game));
        when(repository.save(game)).thenReturn(game);

        assertThat(service().update(masterId, "game-master", gameId, updateRequest())
                .onlinePlatform()).isEqualTo(GameOnlinePlatform.VTTG);
        assertThat(service().update(masterId, "game-master", gameId,
                updateRequest(GameType.ONLINE, GameOnlinePlatform.ROLL20))
                .onlinePlatform()).isEqualTo(GameOnlinePlatform.ROLL20);
        assertThat(service().update(masterId, "game-master", gameId, updateRequest())
                .onlinePlatform()).isEqualTo(GameOnlinePlatform.ROLL20);
        for (GameType type : List.of(GameType.OFFLINE, GameType.TEXT)) {
            assertThat(service().update(masterId, "game-master", gameId,
                    updateRequest(type, GameOnlinePlatform.ROLL20)).onlinePlatform()).isNull();
        }
    }

    /** Тело правки: по умолчанию совпадает с {@link #editableGame}. */
    private UpdateGameRequest updateRequest() {
        return updateRequest(GameType.ONLINE, null);
    }

    /** Тело правки с выбранной платформой и форматом игры. */
    private UpdateGameRequest updateRequest(GameType type, GameOnlinePlatform platform) {
        return new UpdateGameRequest(
                "Проклятие Страда",
                "DND_2024",
                null,
                null,
                null,
                null,
                null,
                "Кампания",
                "Требования",
                null,
                type,
                null,
                null,
                3,
                5,
                null,
                null,
                1,
                false,
                null,
                GameDurationType.CAMPAIGN,
                GameCostType.FREE,
                GameVisibility.PUBLIC, platform, null, null, null, null, null, null, null);
    }

    private Game raisableGame(UUID masterId, Instant listPositionAt) {
        Game game = new Game();
        game.setMasterId(masterId);
        game.setVisibility(GameVisibility.PUBLIC);
        game.setStatus(GameStatus.OPEN);
        game.setListPositionAt(listPositionAt);
        return game;
    }

    private CreateGameRequest withAges(CreateGameRequest source, Integer minAge, Integer maxAge) {
        return new CreateGameRequest(
                source.title(), source.system(), source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(),
                source.playersToStart(), source.maxPlayers(), minAge, maxAge, source.startingLevel(),
                source.crossplayAllowed(), source.requiresCompletePlayerProfile(), source.durationType(),
                source.costType(), source.visibility(), source.onlinePlatform(),
                source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());
    }

    private CreateGameRequest withSystem(CreateGameRequest source, String system) {
        return new CreateGameRequest(
                source.title(), system, source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), source.customSystem(), source.customGenre(),
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());
    }

    private CreateGameRequest withOwnSystemAndGenre(
            CreateGameRequest source, String system, String customSystem, String customGenre) {
        return new CreateGameRequest(
                source.title(), system, source.imageUrl(), source.virtualTableUrl(),
                source.masterChatUrl(), source.gameChatUrl(), source.genres(),
                source.description(), source.requirements(), source.allowedSources(), source.type(),
                source.city(), source.venue(), source.playersToStart(), source.maxPlayers(),
                source.minAge(), source.maxAge(), source.startingLevel(), source.crossplayAllowed(),
                source.requiresCompletePlayerProfile(), source.durationType(), source.costType(),
                source.visibility(), source.onlinePlatform(), customSystem, customGenre,
                source.priceAmount(), source.priceCurrency(), source.paymentType(), source.contactMessengers(), source.schedule());
    }

    private CreateGameRequest request(int playersToStart, int maxPlayers, GameVisibility visibility) {
        return request(playersToStart, maxPlayers, visibility, GameType.ONLINE, null);
    }

    /** Тело создания с выбранной платформой и форматом игры. */
    private CreateGameRequest request(int playersToStart, int maxPlayers, GameVisibility visibility,
                                      GameType type, GameOnlinePlatform platform) {
        return new CreateGameRequest(
                "Проклятие Страда",
                "DND_2024",
                "https://example.org/strahd.jpg",
                "https://vtt.example.org/games/curse-of-strahd",
                "https://t.me/master",
                "https://t.me/+strahd-party",
                Set.of("Готическое фэнтези"),
                "Готическая кампания",
                "Совершеннолетние игроки",
                Set.of("Player's Handbook 2024", "Tasha's Cauldron of Everything"),
                type,
                null,
                null,
                playersToStart,
                maxPlayers,
                18,
                99,
                1,
                true,
                false,
                GameDurationType.CAMPAIGN,
                GameCostType.PAID,
                visibility, platform, null, null,
                new BigDecimal("1500.00"), "RUB", SessionPaymentType.PREPAYMENT, null
        , null);
    }
}
