package club.ttg.findgame.game;

import club.ttg.findgame.common.ApiExceptionHandler;
import club.ttg.findgame.config.SecurityConfiguration;
import club.ttg.findgame.game.api.GameSearchFilter;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({GameController.class, GameSystemController.class})
@Import({SecurityConfiguration.class, ApiExceptionHandler.class})
@TestPropertySource(properties = "auth-service.jwt-secret=" + GameControllerSecurityTest.SECRET)
class GameControllerSecurityTest {

    static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private GameService service;

    @MockitoBean
    private GameSystemService gameSystemService;

    @Test
    void guestCanSearchPublicGames() throws Exception {
        given(service.findPublic(any(GameSearchFilter.class), anyInt(), anyInt(), any())).willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games"))
                .andExpect(status().isOk());
    }

    @Test
    void combinesIncludedAndExcludedSearchParameters() throws Exception {
        given(service.findPublic(any(GameSearchFilter.class), anyInt(), anyInt(), any())).willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games")
                        .param("system", "DND_2024,DND_2014")
                        .param("genre", "Хоррор,HOMEBREW")
                        .param("excludeGenre", " Вестерн ")
                        .param("excludeType", "TEXT")
                        .param("costType", "FREE")
                        .param("minAge", "18")
                        .param("maxAge", "30")
                        .param("scheduleDay", "SATURDAY,SUNDAY")
                        .param("scheduleTimeFrom", "18:00")
                        .param("scheduleTimeTo", "22:30"))
                .andExpect(status().isOk());

        ArgumentCaptor<GameSearchFilter> captor = ArgumentCaptor.forClass(GameSearchFilter.class);
        verify(service).findPublic(captor.capture(), eq(0), eq(20), eq(null));
        GameSearchFilter filter = captor.getValue();
        assertThat(filter.systems()).containsExactlyInAnyOrder("DND_2024", "DND_2014");
        assertThat(filter.genres()).containsExactlyInAnyOrder("хоррор", Genre.HOMEBREW);
        assertThat(filter.excludedGenres()).containsExactly("вестерн");
        assertThat(filter.excludedTypes()).containsExactly(GameType.TEXT);
        assertThat(filter.costTypes()).containsExactly(GameCostType.FREE);
        assertThat(filter.minAge()).isEqualTo(18);
        assertThat(filter.maxAge()).isEqualTo(30);
        assertThat(filter.scheduleDays()).containsExactlyInAnyOrder(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        assertThat(filter.scheduleTimeFrom()).isEqualTo(LocalTime.of(18, 0));
        assertThat(filter.scheduleTimeTo()).isEqualTo(LocalTime.of(22, 30));
    }

    @Test
    void favoriteSearchKnowsWhoIsLooking() throws Exception {
        // Список отметок личный: без смотрящего отбирать нечего, поэтому
        // каталог, открытый и гостю, всё же читает токен, когда он есть.
        UUID viewerId = UUID.randomUUID();

        given(service.findPublic(any(GameSearchFilter.class), anyInt(), anyInt(), any()))
                .willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games")
                        .param("favorite", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(viewerId)))
                .andExpect(status().isOk());

        ArgumentCaptor<GameSearchFilter> captor = ArgumentCaptor.forClass(GameSearchFilter.class);

        verify(service).findPublic(captor.capture(), eq(0), eq(20), eq(viewerId));
        assertThat(captor.getValue().favorite()).isTrue();
    }

    @Test
    void rejectsInvertedAgeRange() throws Exception {
        mockMvc.perform(get("/api/v1/games")
                        .param("minAge", "30")
                        .param("maxAge", "18"))
                .andExpect(status().isBadRequest());

        verify(service, never()).findPublic(any(), anyInt(), anyInt(), any());
    }

    @Test
    void guestCanReadPublicGameById() throws Exception {
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/games/" + gameId))
                .andExpect(status().isOk());

        // Аноним приходит без токена: запросившего нет, кода приглашения тоже.
        verify(service).get(null, gameId, null);
    }

    @Test
    void guestCannotReadOwnGames() throws Exception {
        mockMvc.perform(get("/api/v1/games/my"))
                .andExpect(status().isUnauthorized());

        verify(service, never()).findOwn(any(), any(), anyInt(), anyInt(), any(), anyBoolean());
    }

    @Test
    void ownGamesUseJwtSubjectAsMaster() throws Exception {
        UUID masterId = UUID.randomUUID();
        given(service.findOwn(any(UUID.class), any(), anyInt(), anyInt(), any(), anyBoolean()))
                .willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games/my")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId))
                        .param("page", "1")
                        .param("size", "5"))
                .andExpect(status().isOk());

        verify(service).findOwn(masterId, Set.of(), 1, 5, GamePersonalRole.ALL, false);
    }

    @Test
    void personalRoleUsesAuthenticatedUser() throws Exception {
        UUID userId = UUID.randomUUID();
        given(service.findOwn(any(UUID.class), any(), anyInt(), anyInt(), any(GamePersonalRole.class), anyBoolean()))
                .willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games/my")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(userId))
                        .param("role", "APPLICATIONS"))
                .andExpect(status().isOk());

        verify(service).findOwn(userId, Set.of(), 0, 20, GamePersonalRole.APPLICATIONS, false);
    }

    @Test
    void oldSiteCanReadPublicGamesDirectly() throws Exception {
        given(service.findPublic(any(GameSearchFilter.class), anyInt(), anyInt(), any())).willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games")
                        .header(HttpHeaders.ORIGIN, "https://5e14.ttg.club"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://5e14.ttg.club"));
    }

    @Test
    void devOldSiteCanReadPublicGamesDirectly() throws Exception {
        given(service.findPublic(any(GameSearchFilter.class), anyInt(), anyInt(), any())).willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games")
                        .header(HttpHeaders.ORIGIN, "https://dev.5e14.ttg.club"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://dev.5e14.ttg.club"));
    }

    @Test
    void otherOriginsCannotReadPublicGamesCrossSite() throws Exception {
        mockMvc.perform(get("/api/v1/games")
                        .header(HttpHeaders.ORIGIN, "https://unrelated.example"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void guestCanReadGameSystems() throws Exception {
        mockMvc.perform(get("/api/v1/game-systems"))
                .andExpect(status().isOk());

        verify(gameSystemService).findAll();
    }

    @Test
    void oldSiteCanReadGameSystemsCrossSite() throws Exception {
        mockMvc.perform(get("/api/v1/game-systems")
                        .header(HttpHeaders.ORIGIN, "https://dev.5e14.ttg.club"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://dev.5e14.ttg.club"));
    }

    @Test
    void regularUserCannotAddGameSystem() throws Exception {
        mockMvc.perform(post("/api/v1/moderation/game-systems")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(UUID.randomUUID()))
                        .contentType("application/json")
                        .content("""
                                {"code":"PATHFINDER_2E","name":"Pathfinder 2e"}
                                """))
                .andExpect(status().isForbidden());

        verify(gameSystemService, never()).create(any());
    }

    @Test
    void moderatorCanAddGameSystem() throws Exception {
        mockMvc.perform(post("/api/v1/moderation/game-systems")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(UUID.randomUUID(), "MODERATOR"))
                        .contentType("application/json")
                        .content("""
                                {"code":"PATHFINDER_2E","name":"Pathfinder 2e"}
                                """))
                .andExpect(status().isCreated());

        verify(gameSystemService).create(any());
    }

    @Test
    void moderatorHiddenFilterUsesAuthenticatedMaster() throws Exception {
        UUID masterId = UUID.randomUUID();
        given(service.findOwn(any(UUID.class), any(), anyInt(), anyInt(), any(), anyBoolean()))
                .willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games/my")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId))
                        .param("moderatorHidden", "true"))
                .andExpect(status().isOk());

        verify(service).findOwn(masterId, Set.of(), 0, 20, GamePersonalRole.ALL, true);
    }

    @Test
    void guestCannotReadPersonalOverview() throws Exception {
        mockMvc.perform(get("/api/v1/games/my").param("role", "UPCOMING"))
                .andExpect(status().isUnauthorized());
        verify(service, never()).findOwn(any(), any(), anyInt(), anyInt(), any(), anyBoolean());
    }

    /**
     * `/my` — литеральный путь: он не должен уходить в `/{gameId}` и падать на
     * разборе UUID, поэтому проверяем именно вызов `findOwn`, а не `get`.
     */
    @Test
    void ownGamesPathIsNotTreatedAsGameId() throws Exception {
        given(service.findOwn(any(UUID.class), any(), anyInt(), anyInt(), any(), anyBoolean()))
                .willReturn(Page.empty());

        mockMvc.perform(get("/api/v1/games/my")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(UUID.randomUUID())))
                .andExpect(status().isOk());

        verify(service, never()).get(any(), any(), any());
    }

    @Test
    void ownerReadsOwnPrivateGameWithoutInviteCode() throws Exception {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/games/" + gameId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId)))
                .andExpect(status().isOk());

        // Владелец узнаётся по токену: кода приглашения у автора своей же
        // приватной игры в адресной строке нет.
        verify(service).get(masterId, gameId, null);
    }

    @Test
    void moderatorReadsGameInModerationMode() throws Exception {
        UUID moderatorId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/games/" + gameId)
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(moderatorId, "MODERATOR")))
                .andExpect(status().isOk());

        verify(service).getForModeration(moderatorId, gameId);
    }

    @Test
    void adminReadsGameInModerationMode() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/games/" + gameId)
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(adminId, "ADMIN")))
                .andExpect(status().isOk());

        verify(service).getForModeration(adminId, gameId);
    }

    @Test
    void guestCannotCreateGame() throws Exception {
        mockMvc.perform(post("/api/v1/games")
                        .contentType("application/json")
                        .content(validRequest()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedMasterIdComesFromJwtSubject() throws Exception {
        UUID masterId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/games")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId))
                        .contentType("application/json")
                        .content(validRequest()))
                .andExpect(status().isCreated());

        verify(service).create(eq(masterId), eq("game-master"), anyString(), any());
    }

    @Test
    void activeGameLimitReturnsConflict() throws Exception {
        given(service.create(any(UUID.class), anyString(), anyString(), any()))
                .willThrow(ActiveGameLimitExceededException.forFreeMaster());

        mockMvc.perform(post("/api/v1/games")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(UUID.randomUUID()))
                        .contentType("application/json")
                        .content(validRequest()))
                .andExpect(status().isConflict());
    }

    @Test
    void unreadableBodyExplainsItself() throws Exception {
        // Раньше 400 уходил с пустым телом, и сайт показывал текст запроса.
        mockMvc.perform(post("/api/v1/games")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(UUID.randomUUID()))
                        .contentType("application/json")
                        .content(validRequest().replace("\"ONLINE\"", "\"LIVE\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Запрос не разобран"))
                .andExpect(jsonPath("$.detail").isNotEmpty());

        verify(service, never()).create(any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "\"   \""})
    void gameWithoutMasterContactIsRejected(String contact) throws Exception {
        // Без контакта игроку не через что задать вопрос мастеру до заявки.
        String body = validRequest().replace("\"https://t.me/master\"", contact);
        String token = "Bearer " + issueToken(UUID.randomUUID());

        mockMvc.perform(post("/api/v1/games")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.masterChatUrl").isNotEmpty());
        mockMvc.perform(put("/api/v1/games/{gameId}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.masterChatUrl").isNotEmpty());

        verify(service, never()).create(any(), any(), any(), any());
        verify(service, never()).update(any(), any(), any(), any());
    }

    @Test
    void malformedTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/v1/games")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer garbage")
                        .contentType("application/json")
                        .content(validRequest()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerCanCloseGame() throws Exception {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(patch("/api/v1/games/{gameId}/close", gameId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId)))
                .andExpect(status().isNoContent());

        verify(service).close(masterId, gameId);
    }

    @Test
    void guestCannotEditGame() throws Exception {
        mockMvc.perform(put("/api/v1/games/{gameId}", UUID.randomUUID())
                        .contentType("application/json")
                        .content(validRequest()))
                .andExpect(status().isUnauthorized());

        verify(service, never()).update(any(), any(), any(), any());
    }

    @Test
    void editUsesJwtSubjectAsMaster() throws Exception {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(put("/api/v1/games/{gameId}", gameId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId))
                        .contentType("application/json")
                        .content(validRequest()))
                .andExpect(status().isOk());

        // Владельца берём только из токена: подменить его телом запроса нельзя.
        verify(service).update(eq(masterId), any(), eq(gameId), any());
    }

    @Test
    void editRejectsInvalidBody() throws Exception {
        mockMvc.perform(put("/api/v1/games/{gameId}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(UUID.randomUUID()))
                        .contentType("application/json")
                        .content("""
                                {"title":"","system":"DND_2024"}
                                """))
                .andExpect(status().isBadRequest());

        verify(service, never()).update(any(), any(), any(), any());
    }

    @Test
    void editByStrangerIsForbidden() throws Exception {
        given(service.update(any(), any(), any(), any()))
                .willThrow(new GameAccessDeniedException());

        mockMvc.perform(put("/api/v1/games/{gameId}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(UUID.randomUUID()))
                        .contentType("application/json")
                        .content(validRequest()))
                .andExpect(status().isForbidden());
    }

    @Test
    void guestCannotCloseGame() throws Exception {
        mockMvc.perform(patch("/api/v1/games/{gameId}/close", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerCanRaiseGame() throws Exception {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(patch("/api/v1/games/{gameId}/raise", gameId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId)))
                .andExpect(status().isOk());

        verify(service).raise(masterId, "game-master", gameId);
    }

    @Test
    void guestCannotRaiseGame() throws Exception {
        mockMvc.perform(patch("/api/v1/games/{gameId}/raise", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerCanKeepGameActive() throws Exception {
        UUID masterId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(patch("/api/v1/games/{gameId}/keep-active", gameId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(masterId)))
                .andExpect(status().isOk());

        verify(service).keepActive(masterId, gameId);
    }

    @Test
    void guestCannotKeepGameActive() throws Exception {
        mockMvc.perform(patch("/api/v1/games/{gameId}/keep-active", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void raiseCooldownReturnsTooManyRequests() throws Exception {
        UUID gameId = UUID.randomUUID();
        Instant availableAt = Instant.now().plus(1, ChronoUnit.HOURS);
        given(service.raise(any(UUID.class), anyString(), eq(gameId)))
                .willThrow(new GameRaiseCooldownException(availableAt));

        mockMvc.perform(patch("/api/v1/games/{gameId}/raise", gameId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + issueToken(UUID.randomUUID())))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void guestCannotDeleteGame() throws Exception {
        mockMvc.perform(delete("/api/v1/games/{gameId}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void regularUserCannotDeleteGame() throws Exception {
        mockMvc.perform(delete("/api/v1/games/{gameId}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(UUID.randomUUID(), "USER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void administratorCanDeleteGame() throws Exception {
        UUID moderatorId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(delete("/api/v1/games/{gameId}", gameId)
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(moderatorId, "ADMIN"))
                        .contentType("application/json")
                        .content("""
                                {"reason":"Нарушение правил"}
                                """))
                .andExpect(status().isNoContent());

        verify(service).delete(moderatorId, gameId, "Нарушение правил");
    }

    @Test
    void moderatorCanDeleteGame() throws Exception {
        UUID moderatorId = UUID.randomUUID();
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(delete("/api/v1/games/{gameId}", gameId)
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(moderatorId, "MODERATOR")))
                .andExpect(status().isNoContent());

        verify(service).delete(moderatorId, gameId, null);
    }

    @Test
    void deletionReasonCannotBeBlank() throws Exception {
        UUID gameId = UUID.randomUUID();

        mockMvc.perform(delete("/api/v1/games/{gameId}", gameId)
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + issueToken(UUID.randomUUID(), "ADMIN"))
                        .contentType("application/json")
                        .content("""
                                {"reason":"   "}
                                """))
                .andExpect(status().isBadRequest());

        verify(service, never()).delete(any(), eq(gameId), any());
    }

    private String validRequest() {
        return """
                {
                  "title": "Проклятие Страда",
                  "system": "DND_2024",
                  "description": "Готическая кампания",
                  "requirements": "Стабильное участие",
                  "masterChatUrl": "https://t.me/master",
                  "type": "ONLINE",
                  "playersToStart": 3,
                  "maxPlayers": 5,
                  "startingLevel": 1,
                  "durationType": "CAMPAIGN",
                  "costType": "FREE",
                  "visibility": "PUBLIC"
                }
                """;
    }

    private String issueToken(UUID userId) {
        return issueToken(userId, "USER");
    }

    private String issueToken(UUID userId, String role) {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        return Jwts.builder()
                .subject(userId.toString())
                .claim("username", "game-master")
                .claim("roles", List.of(role))
                .issuedAt(Date.from(Instant.now().minus(1, ChronoUnit.MINUTES)))
                .expiration(Date.from(Instant.now().plus(1, ChronoUnit.HOURS)))
                .signWith(key)
                .compact();
    }
}
