package club.ttg.findgame.game.api;

import club.ttg.findgame.game.GameScheduleFrequency;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Set;

/**
 * Обычное расписание игры: «по субботам, 19:00 МСК», «раз в месяц».
 *
 * Это обещание мастера в объявлении, а не сами встречи: даты по-прежнему
 * назначаются сессиям.
 */
public record GameSchedule(
        @Schema(description = "Как часто собирается игра; без значения расписание снимается", example = "WEEKLY")
        GameScheduleFrequency frequency,

        @Schema(description = "Дни недели; только у WEEKLY и BIWEEKLY, можно не указывать", example = "[\"SATURDAY\"]")
        Set<@NotNull DayOfWeek> daysOfWeek,

        @JsonFormat(pattern = "HH:mm")
        @Schema(description = "Время начала по Москве; можно не указывать", type = "string", example = "19:00")
        LocalTime timeOfDay
) {
}
