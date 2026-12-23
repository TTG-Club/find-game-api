package club.ttg.findgame.game.api;

import club.ttg.findgame.common.SiteUrl;
import club.ttg.findgame.game.ContactMessenger;
import club.ttg.findgame.game.GameCostType;
import club.ttg.findgame.game.GameDurationType;
import club.ttg.findgame.game.GameOnlinePlatform;
import club.ttg.findgame.game.GameType;
import club.ttg.findgame.game.GameVisibility;
import club.ttg.findgame.session.SessionPaymentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

import java.math.BigDecimal;
import java.util.Set;

/**
 * Изменение своей игры мастером. Поля и ограничения повторяют создание:
 * форма редактирования — та же самая, и правила у неё должны совпадать.
 *
 * Статус игры сюда не входит: его меняет отдельный метод завершения.
 * Идентификатор мастера берётся из access-токена, а не из тела запроса.
 */
public record UpdateGameRequest(
        @NotBlank @Size(max = 150)
        @Schema(example = "Проклятие Страда")
        String title,
        @NotBlank @Size(max = 30)
        @Schema(example = "DND_2024")
        String system,
        @Pattern(regexp = SiteUrl.PATTERN, message = SiteUrl.MESSAGE)
        @Size(max = 2048)
        @Schema(example = "/s3/games/curse-of-strahd.webp")
        String imageUrl,
        @URL @Size(max = 2048)
        @Schema(example = "https://vtt.example.org/games/curse-of-strahd")
        String virtualTableUrl,

        @NotBlank(message = "Укажите ссылку для связи с мастером")
        @URL @Size(max = 2048)
        @Schema(description = "Контакт мастера: по ссылке с ним связываются до заявки", example = "https://t.me/master")
        String masterChatUrl,

        @URL @Size(max = 2048)
        @Schema(example = "https://t.me/+strahd-party")
        String gameChatUrl,

        @Size(max = 10)
        @Schema(example = "[\"Готическое фэнтези\", \"Хоррор\"]")
        Set<@NotBlank @Size(max = 100) String> genres,
        @NotBlank @Size(max = 20_000)
        String description,
        @NotBlank @Size(max = 10_000)
        String requirements,
        @Size(max = 50)
        Set<@NotBlank @Size(max = 120) String> allowedSources,
        @NotNull
        GameType type,
        @Size(max = 120)
        @Schema(example = "Москва")
        String city,
        @Size(max = 300)
        @Schema(example = "Клуб «Кубик», Пятницкая 12")
        String venue,
        @Min(1) @Max(100)
        int playersToStart,
        @Min(1) @Max(100)
        int maxPlayers,
        @Min(0) @Max(120)
        Integer minAge,
        @Min(0) @Max(120)
        Integer maxAge,
        @Min(1) @Max(20)
        int startingLevel,
        @Schema(
                description = "Разрешён ли игроку персонаж другого пола",
                example = "true",
                defaultValue = "false"
        )
        Boolean crossplayAllowed,
        @Schema(
                description = "Можно ли подать заявку только с заполненным профилем игрока",
                example = "true",
                defaultValue = "false"
        )
        Boolean requiresCompletePlayerProfile,
        @NotNull
        GameDurationType durationType,
        @NotNull
        GameCostType costType,
        @NotNull
        GameVisibility visibility,
        @Schema(description = "Платформа только для онлайн-игр; без значения сохраняется текущая")
        GameOnlinePlatform onlinePlatform,
        @Size(max = 120)
        @Schema(description = "Название своей системы; обязательно при system = HOMEBREW", example = "Мир Тьмы по домашним правилам")
        String customSystem,
        @Size(max = 100)
        @Schema(description = "Жанр, которого нет в списке жанров", example = "Хоррор-комедия")
        String customGenre,
        @DecimalMin(value = "0.01") @Digits(integer = 10, fraction = 2)
        @Schema(description = "Стоимость сессии по умолчанию; без всех трёх полей у платной игры сохраняется текущая", example = "1500.00")
        BigDecimal priceAmount,
        @Pattern(regexp = "[A-Z]{3}", message = "должно содержать трёхбуквенный код валюты ISO 4217")
        @Schema(example = "RUB")
        String priceCurrency,
        SessionPaymentType paymentType,

        @Size(max = 4)
        @Schema(description = "Мессенджеры, один из которых игрок обязан указать в заявке; без значения сохраняются текущие, пустой список снимает требование", example = "[\"TELEGRAM\", \"DISCORD\"]")
        Set<@NotNull ContactMessenger> contactMessengers,

        @Valid
        @Schema(description = "Обычное расписание игры; без значения сохраняется текущее, объект без frequency снимает его")
        GameSchedule schedule
) {
}
