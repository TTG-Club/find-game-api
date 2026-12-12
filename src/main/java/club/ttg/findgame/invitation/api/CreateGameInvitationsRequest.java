package club.ttg.findgame.invitation.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Кого мастер зовёт в игру: по почте и по нику. Ник интерфейс заранее
 * превращает в идентификатор игрока — имена живут не в этом сервисе.
 * Всего приглашённых не больше, чем свободных мест.
 *
 * @param emails Почтовые адреса: туда уйдёт письмо со ссылкой на игру.
 * @param playerIds Игроки сайта: им придёт уведомление.
 */
public record CreateGameInvitationsRequest(
        @Size(max = 20)
        @Schema(example = "[\"player@example.com\"]")
        List<@NotBlank @Email @Size(max = 320) String> emails,

        @Size(max = 20)
        List<@NotNull UUID> playerIds
) {
}
