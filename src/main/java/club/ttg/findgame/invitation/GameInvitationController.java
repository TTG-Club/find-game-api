package club.ttg.findgame.invitation;

import club.ttg.findgame.invitation.api.CreateGameInvitationsRequest;
import club.ttg.findgame.invitation.api.GameInvitationResponse;
import club.ttg.findgame.invitation.api.ReceivedInvitationResponse;
import club.ttg.findgame.registration.api.CreateGameRegistrationRequest;
import club.ttg.findgame.registration.api.GameRegistrationResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Приглашения мастера в игру: по почте и по нику. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Game invitations")
@SecurityRequirement(name = "bearerAuth")
public class GameInvitationController {

    private final GameInvitationService service;

    public GameInvitationController(GameInvitationService service) {
        this.service = service;
    }

    @PostMapping("/games/{gameId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Позвать игроков в свою игру по почте и по нику",
            description = "Каждое неотвеченное приглашение занимает свободное место")
    public List<GameInvitationResponse> invite(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId,
            @Valid @RequestBody CreateGameInvitationsRequest request
    ) {
        return service.invite(userId(jwt), gameId, request);
    }

    @GetMapping("/games/{gameId}/invitations")
    @Operation(summary = "Приглашения своей игры")
    public List<GameInvitationResponse> findAllForMaster(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.findAllForMaster(userId(jwt), gameId);
    }

    @DeleteMapping("/games/{gameId}/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Отозвать неотвеченное приглашение")
    public void cancel(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId,
            @PathVariable UUID invitationId
    ) {
        service.cancel(userId(jwt), gameId, invitationId);
    }

    @GetMapping("/games/{gameId}/invitations/me")
    @Operation(summary = "Своё неотвеченное приглашение в игру",
            description = "Если приглашения нет, возвращает 204 без тела")
    public ResponseEntity<ReceivedInvitationResponse> findOwn(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID gameId
    ) {
        return service.findOwn(userId(jwt), gameId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/invitations/by-token")
    @Operation(summary = "Приглашение по ссылке из письма", description = "Доступно без входа")
    public ReceivedInvitationResponse findByToken(@RequestParam UUID token) {
        return service.findByToken(token);
    }

    @PostMapping("/invitations/{invitationId}/accept")
    @Operation(summary = "Принять приглашение и войти в состав игры")
    public GameRegistrationResponse accept(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID invitationId,
            @RequestParam(required = false) UUID token,
            @Valid @RequestBody CreateGameRegistrationRequest request
    ) {
        return service.accept(userId(jwt), invitationId, token, request);
    }

    @PostMapping("/invitations/{invitationId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Отказаться от приглашения",
            description = "Приглашение по почте можно отклонить без входа — по токену из письма")
    public void decline(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID invitationId,
            @RequestParam(required = false) UUID token
    ) {
        service.decline(jwt == null ? null : userId(jwt), invitationId, token);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
