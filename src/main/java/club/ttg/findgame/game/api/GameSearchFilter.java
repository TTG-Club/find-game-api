package club.ttg.findgame.game.api;

import club.ttg.findgame.game.GameCostType;
import club.ttg.findgame.game.GameDurationType;
import club.ttg.findgame.game.GameStatus;
import club.ttg.findgame.game.GameType;
import club.ttg.findgame.game.Genre;
import club.ttg.findgame.game.InvalidGameDetailsException;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public record GameSearchFilter(
        Set<String> systems,
        Set<String> excludedSystems,
        /**
         * Жанры из списка по названию, без учёта регистра. {@link Genre#HOMEBREW}
         * отбирает игры со своим жанром; внутри набора условия объединяются
         * через «или», как и у остальных наборов.
         */
        Set<String> genres,
        Set<String> excludedGenres,
        Set<GameType> types,
        Set<GameType> excludedTypes,
        Set<GameDurationType> durationTypes,
        Set<GameDurationType> excludedDurationTypes,
        Set<GameCostType> costTypes,
        Set<GameCostType> excludedCostTypes,
        Set<GameStatus> statuses,
        Set<GameStatus> excludedStatuses,
        Set<String> cities,
        Set<String> excludedCities,
        Boolean crossplayAllowed,
        Integer minAge,
        Integer maxAge,
        /**
         * Сколько мест в игре ещё свободно, не больше этого числа. Ищет почти
         * собранный стол: {@code 1} оставляет в выдаче игры, где не занято
         * ровно одно место. Место занимает любая неотклонённая заявка, как и в
         * {@code takenSeats} карточки.
         */
        Integer maxFreeSeats,
        /**
         * Скольких игроков игре не хватает до минимума, с которого мастер её
         * начинает, не больше этого числа. {@code 1} оставляет столы, которым
         * до старта нужен ровно один человек, {@code 0} — те, что уже набрали
         * минимум, но ещё берут игроков.
         */
        Integer maxSeatsToStart,
        /**
         * Оставить только отмеченные игры. Список избранного личный, поэтому
         * отбор имеет смысл лишь для вошедшего: гостю отмечать нечем, и
         * выдача для него пуста.
         */
        Boolean favorite,
        /**
         * Дни недели из расписания игры: подходит игра, которая собирается
         * хотя бы в один из них. Ежедневная игра подходит под любой день, а
         * игра без указанных дней в такой отбор не попадает.
         */
        Set<DayOfWeek> scheduleDays,
        /**
         * Границы обычного времени начала по Москве, включительно. Начало
         * позже конца означает промежуток через полночь: с 22:00 до 02:00.
         */
        LocalTime scheduleTimeFrom,
        LocalTime scheduleTimeTo
) {

    public static GameSearchFilter empty() {
        return new GameSearchFilter(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null);
    }

    public GameSearchFilter {
        systems = immutable(systems);
        excludedSystems = immutable(excludedSystems);
        genres = normalizeGenres(genres);
        excludedGenres = normalizeGenres(excludedGenres);
        types = immutable(types);
        excludedTypes = immutable(excludedTypes);
        durationTypes = immutable(durationTypes);
        excludedDurationTypes = immutable(excludedDurationTypes);
        costTypes = immutable(costTypes);
        excludedCostTypes = immutable(excludedCostTypes);
        statuses = immutable(statuses);
        excludedStatuses = immutable(excludedStatuses);
        cities = normalizeCities(cities);
        excludedCities = normalizeCities(excludedCities);
        scheduleDays = immutable(scheduleDays);

        if (minAge != null && maxAge != null && minAge > maxAge) {
            throw new InvalidGameDetailsException("Минимальный возраст поиска не может превышать максимальный");
        }
    }

    private static <T> Set<T> immutable(Set<T> values) {
        return values == null ? Set.of() : Set.copyOf(values);
    }

    private static Set<String> normalizeCities(Set<String> cities) {
        if (cities == null) {
            return Set.of();
        }
        return cities.stream()
                .map(String::trim)
                .filter(city -> !city.isEmpty())
                .map(city -> city.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Названия приводятся к ключу справочника; значение «свой жанр» остаётся как есть. */
    private static Set<String> normalizeGenres(Set<String> genres) {
        if (genres == null) {
            return Set.of();
        }
        return genres.stream()
                .map(String::strip)
                .filter(genre -> !genre.isEmpty())
                .map(genre -> Genre.HOMEBREW.equals(genre) ? genre : Genre.normalize(genre))
                .collect(Collectors.toUnmodifiableSet());
    }
}
