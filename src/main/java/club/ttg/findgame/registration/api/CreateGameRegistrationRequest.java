package club.ttg.findgame.registration.api;

import club.ttg.findgame.common.SiteUrl;
import club.ttg.findgame.game.ContactMessenger;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * Заявка игрока в игру. Лист персонажа необязателен, и приложить его можно
 * двумя способами: ссылкой или именем персонажа — у кого-то листа на сайте
 * просто нет. Оба поля независимы: игрок вправе указать и то, и другое.
 *
 * Контакты нужны мастеру, чтобы связаться с игроком: если он выбрал в игре
 * мессенджеры, игрок указывает хотя бы один из них.
 */
public record CreateGameRegistrationRequest(
        @Pattern(regexp = SiteUrl.PATTERN, message = SiteUrl.MESSAGE)
        @Size(max = 2048)
        @Schema(example = "/tools/character-sheet/shared/9d1f1d0e")
        String characterSheetUrl,

        @Size(max = 100)
        @Schema(example = "Тассельхоф Непоседа")
        String characterName,

        @Size(max = 4)
        @Schema(
                description = "Как связаться с игроком: ник или ссылка по мессенджеру. "
                        + "Если мастер выбрал мессенджеры, нужен хотя бы один из них",
                example = "{\"TELEGRAM\": \"@tasslehoff\"}"
        )
        Map<@NotNull ContactMessenger, @NotBlank @Size(max = 200) String> contacts
) {
}
