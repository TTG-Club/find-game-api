package club.ttg.findgame.game;

import club.ttg.findgame.game.api.GameSchedule;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Контракт расписания с клиентом: время ходит как {@code HH:mm}. */
class GameScheduleJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void timeIsWrittenWithoutSeconds() {
        GameSchedule schedule = new GameSchedule(
                GameScheduleFrequency.WEEKLY, Set.of(DayOfWeek.SATURDAY), LocalTime.of(19, 0));

        String json = mapper.writeValueAsString(schedule);

        assertThat(json).contains("\"timeOfDay\":\"19:00\"");
        assertThat(mapper.readValue(json, GameSchedule.class)).isEqualTo(schedule);
    }

    @Test
    void emptyObjectClearsSchedule() {
        assertThat(mapper.readValue("{}", GameSchedule.class)).isEqualTo(new GameSchedule(null, null, null));
    }
}
