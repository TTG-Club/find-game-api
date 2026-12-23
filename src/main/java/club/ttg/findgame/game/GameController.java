package club.ttg.findgame.game;

import club.ttg.findgame.game.api.CreateGameRequest;
import club.ttg.findgame.game.api.GameResponse;
import club.ttg.findgame.game.api.DeleteGameRequest;
import club.ttg.findgame.game.api.GameSearchFilter;
import club.ttg.findgame.game.api.UpdateGameRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Validated
@RestController
@RequestMapping("/api/v1/games")
@Tag(name = "Games")
public class GameController {

    private static final Set<String> MODERATION_ROLES = Set.of("ADMIN", "MODERATOR");

    private final GameService service;

    public GameController(GameService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Создать игру")
    @SecurityRequirement(name = "bearerAuth")
    public GameResponse create(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateGameRequest request
    ) {
        return service.create(
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString("username"),
                jwt.getTokenValue(),
                request);
    }

    /**
     * Каталог открыт и гостю, поэтому токен здесь необязателен. Нужен он
     * только отбору по избранному: список отметок личный, и без входа он пуст.
     */
    @GetMapping
    @Operation(summary = "Найти публичные игры")
    public Page<GameResponse> findPublic(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Set<String> system,
            @RequestParam(required = false) Set<String> excludeSystem,
            @RequestParam(required = false) Set<String> genre,
            @RequestParam(required = false) Set<String> excludeGenre,
            @RequestParam(required = false) Set<GameType> type,
            @RequestParam(required = false) Set<GameType> excludeType,
            @RequestParam(required = false) Set<GameDurationType> durationType,
            @RequestParam(required = false) Set<GameDurationType> excludeDurationType,
            @RequestParam(required = false) Set<GameCostType> costType,
            @RequestParam(required = false) Set<GameCostType> excludeCostType,
            @RequestParam(required = false) Set<GameStatus> status,
            @RequestParam(required = false) Set<GameStatus> excludeStatus,
            @RequestParam(required = false) Set<String> city,
            @RequestParam(required = false) Set<String> excludeCity,
            @RequestParam(required = false) Boolean crossplayAllowed,
            @RequestParam(required = false) @Min(0) @Max(150) Integer minAge,
            @RequestParam(required = false) @Min(0) @Max(150) Integer maxAge,
            @RequestParam(required = false) @Min(1) @Max(100) Integer maxFreeSeats,
            @RequestParam(required = false) @Min(0) @Max(100) Integer maxSeatsToStart,
            @RequestParam(required = false) Boolean favorite,
            @RequestParam(required = false) Set<DayOfWeek> scheduleDay,
            @RequestParam(required = false) @DateTimeFormat(pattern = "HH:mm") LocalTime scheduleTimeFrom,
            @RequestParam(required = false) @DateTimeFormat(pattern = "HH:mm") LocalTime scheduleTimeTo,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        GameSearchFilter filter = new GameSearchFilter(
                system, excludeSystem, genre, excludeGenre, type, excludeType,
                durationType, excludeDurationType, costType, excludeCostType,
                status, excludeStatus, city, excludeCity, crossplayAllowed, minAge, maxAge,
                maxFreeSeats, maxSeatsToStart, favorite, scheduleDay, scheduleTimeFrom, scheduleTimeTo);
        return service.findPublic(filter, page, size, jwt == null ? null : UUID.fromString(jwt.getSubject()));
    }

    @GetMapping("/my")
    @Operation(summary = "Получить свои игры: публичные и приватные, в любом статусе")
    @SecurityRequirement(name = "bearerAuth")
    public Page<GameResponse> findOwn(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Set<GameStatus> status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "ALL") GamePersonalRole role,
            @RequestParam(defaultValue = "false") boolean moderatorHidden
    ) {
        if (role == GamePersonalRole.ALL) {
            return service.findOwn(
                    UUID.fromString(jwt.getSubject()), status == null ? Set.of() : status,
                    page, size, GamePersonalRole.ALL, moderatorHidden);
        }
        return service.findOwn(
                UUID.fromString(jwt.getSubject()),
                status == null ? Set.of() : status,
                page,
                size,
                role,
                moderatorHidden);
    }

    @GetMapping("/{gameId}")
    @Operation(summary = "Получить доступную игру, включая скрытую для ADMIN или MODERATOR")
    public GameResponse get(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId,
            @RequestParam(required = false) UUID inviteCode
    ) {
        UUID requesterId = jwt == null ? null : UUID.fromString(jwt.getSubject());

        if (canModerate(jwt)) {
            return service.getForModeration(requesterId, gameId);
        }
        return service.get(requesterId, gameId, inviteCode);
    }

    private static boolean canModerate(Jwt jwt) {
        if (jwt == null) {
            return false;
        }
        List<String> roles = jwt.getClaimAsStringList("roles");
        return roles != null && roles.stream().anyMatch(MODERATION_ROLES::contains);
    }

    @PutMapping("/{gameId}")
    @Operation(summary = "Изменить свою игру")
    @SecurityRequirement(name = "bearerAuth")
    public GameResponse update(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId,
            @Valid @RequestBody UpdateGameRequest request
    ) {
        return service.update(
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString("username"),
                gameId,
                request);
    }

    @PatchMapping("/{gameId}/close")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Завершить свою игру")
    @SecurityRequirement(name = "bearerAuth")
    public void close(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        service.close(UUID.fromString(jwt.getSubject()), gameId);
    }

    @PatchMapping("/{gameId}/recruitment/close")
    @Operation(summary = "Закрыть набор в свою игру")
    @SecurityRequirement(name = "bearerAuth")
    public GameResponse closeRecruitment(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.closeRecruitment(UUID.fromString(jwt.getSubject()), gameId);
    }

    @PatchMapping("/{gameId}/recruitment/open")
    @Operation(summary = "Открыть набор в свою игру снова")
    @SecurityRequirement(name = "bearerAuth")
    public GameResponse openRecruitment(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.openRecruitment(UUID.fromString(jwt.getSubject()), gameId);
    }

    @PatchMapping("/{gameId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Отменить свою игру")
    @SecurityRequirement(name = "bearerAuth")
    public void cancel(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        service.cancel(UUID.fromString(jwt.getSubject()), gameId);
    }

    @PatchMapping("/{gameId}/keep-active")
    @Operation(summary = "Подтвердить, что своя игра ещё актуальна")
    @SecurityRequirement(name = "bearerAuth")
    public GameResponse keepActive(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.keepActive(UUID.fromString(jwt.getSubject()), gameId);
    }

    @PatchMapping("/{gameId}/raise")
    @Operation(summary = "Поднять свою игру в публичном списке")
    @SecurityRequirement(name = "bearerAuth")
    public GameResponse raise(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.raise(
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString("username"),
                gameId);
    }

    @DeleteMapping("/{gameId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Скрыть игру мягким удалением (ADMIN или MODERATOR)")
    @SecurityRequirement(name = "bearerAuth")
    public void delete(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId,
            @Valid @RequestBody(required = false) DeleteGameRequest request
    ) {
        service.delete(
                UUID.fromString(jwt.getSubject()), gameId,
                request == null ? null : request.reason());
    }
}
