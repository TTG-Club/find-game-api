package club.ttg.findgame.registration;

import club.ttg.findgame.registration.api.GameJoinLinkResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Ссылка быстрого входа в игру: управляет ею только мастер. */
@RestController
@RequestMapping("/api/v1/games/{gameId}/join-link")
@Tag(name = "Game join link")
@SecurityRequirement(name = "bearerAuth")
public class GameJoinLinkController {

    private final GameJoinLinkService service;

    public GameJoinLinkController(GameJoinLinkService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Получить ссылку быстрого входа", description = "code = null — ссылка выключена.")
    public GameJoinLinkResponse get(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.get(userId(jwt), gameId);
    }

    @PostMapping
    @Operation(summary = "Выпустить новую ссылку быстрого входа", description = "Прежняя ссылка перестаёт работать.")
    public GameJoinLinkResponse regenerate(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.regenerate(userId(jwt), gameId);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Выключить ссылку быстрого входа")
    public void disable(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        service.disable(userId(jwt), gameId);
    }

    private UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
