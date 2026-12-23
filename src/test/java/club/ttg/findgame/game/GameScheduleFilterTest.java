package club.ttg.findgame.game;

import club.ttg.findgame.favorite.FavoriteGame;
import club.ttg.findgame.game.api.GameSearchFilter;
import club.ttg.findgame.registration.GameRegistration;
import club.ttg.findgame.session.GameSession;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Выполняет отбор по расписанию на отдельной базе в памяти. */
class GameScheduleFilterTest {

    private SessionFactory sessionFactory;
    private Session session;

    @BeforeEach
    void setUp() {
        sessionFactory = new Configuration()
                .addAnnotatedClass(Game.class)
                .addAnnotatedClass(Genre.class)
                .addAnnotatedClass(FavoriteGame.class)
                .addAnnotatedClass(GameRegistration.class)
                .addAnnotatedClass(GameSession.class)
                .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:game-schedule-filter;MODE=PostgreSQL")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                .buildSessionFactory();
        session = sessionFactory.openSession();

        var transaction = session.beginTransaction();
        persist("без расписания", null, Set.of(), null);
        persist("ежедневно 22:00", GameScheduleFrequency.DAILY, Set.of(), LocalTime.of(22, 0));
        persist("сб и вс 19:00", GameScheduleFrequency.WEEKLY,
                Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), LocalTime.of(19, 0));
        persist("пн 01:00", GameScheduleFrequency.BIWEEKLY, Set.of(DayOfWeek.MONDAY), LocalTime.of(1, 0));
        persist("вт без времени", GameScheduleFrequency.WEEKLY, Set.of(DayOfWeek.TUESDAY), null);
        transaction.commit();
        session.clear();
    }

    @AfterEach
    void tearDown() {
        session.close();
        sessionFactory.close();
    }

    @Test
    void withoutConditionsKeepsAllGames() {
        assertThat(find(null, null, null)).hasSize(5);
    }

    @Test
    void dayMatchesAnyListedDayAndDailyGames() {
        assertThat(find(Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), null, null))
                .containsExactlyInAnyOrder("сб и вс 19:00", "ежедневно 22:00");
        assertThat(find(Set.of(DayOfWeek.TUESDAY), null, null))
                .containsExactlyInAnyOrder("вт без времени", "ежедневно 22:00");
    }

    @Test
    void timeBoundsAreInclusiveAndSkipGamesWithoutTime() {
        assertThat(find(null, LocalTime.of(19, 0), LocalTime.of(22, 0)))
                .containsExactlyInAnyOrder("сб и вс 19:00", "ежедневно 22:00");
        assertThat(find(null, LocalTime.of(20, 0), null)).containsExactly("ежедневно 22:00");
        assertThat(find(null, null, LocalTime.of(18, 0))).containsExactly("пн 01:00");
    }

    @Test
    void invertedTimeRangeCrossesMidnight() {
        assertThat(find(null, LocalTime.of(22, 0), LocalTime.of(2, 0)))
                .containsExactlyInAnyOrder("ежедневно 22:00", "пн 01:00");
    }

    @Test
    void dayAndTimeAreCombined() {
        assertThat(find(Set.of(DayOfWeek.SATURDAY), LocalTime.of(18, 0), LocalTime.of(20, 0)))
                .containsExactly("сб и вс 19:00");
    }

    private List<String> find(Set<DayOfWeek> days, LocalTime from, LocalTime to) {
        GameSearchFilter filter = new GameSearchFilter(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                days, from, to);
        GameRepository repository = new JpaRepositoryFactory(session).getRepository(GameRepository.class);
        return repository.findAll(GameSpecifications.publicGames(filter, null)).stream()
                .map(Game::getTitle)
                .toList();
    }

    private void persist(
            String title,
            GameScheduleFrequency frequency,
            Set<DayOfWeek> days,
            LocalTime time
    ) {
        Game game = new Game();
        game.setMasterId(UUID.randomUUID());
        game.setSystem("DND_2024");
        game.setDescription("Описание");
        game.setRequirements("Требования");
        game.setType(GameType.ONLINE);
        game.setPlayersToStart(1);
        game.setMaxPlayers(5);
        game.setStartingLevel(1);
        game.setStatus(GameStatus.OPEN);
        game.setDurationType(GameDurationType.CAMPAIGN);
        game.setCostType(GameCostType.FREE);
        game.setVisibility(GameVisibility.PUBLIC);
        game.setTitle(title);
        game.setScheduleFrequency(frequency);
        game.setScheduleDays(days);
        game.setScheduleTime(time);
        session.persist(game);
    }
}
