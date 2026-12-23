package club.ttg.findgame.game;

import club.ttg.findgame.favorite.FavoriteGame;
import club.ttg.findgame.game.api.GameSearchFilter;
import club.ttg.findgame.registration.GameRegistration;
import club.ttg.findgame.registration.RegistrationStatus;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

final class GameSpecifications {

    private GameSpecifications() {
    }

    /**
     * Условия публичного поиска.
     *
     * @param filter Условия отбора.
     * @param viewerId Кто смотрит выдачу; {@code null} — гость. Нужен только
     * отбору по избранному: список отметок личный.
     */
    static Specification<Game> publicGames(GameSearchFilter filter, UUID viewerId) {
        return (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(criteriaBuilder.equal(root.get("visibility"), GameVisibility.PUBLIC));
            predicates.add(criteriaBuilder.isNull(root.get("deletedAt")));
            // В поиске только открытые игры: сыгранная и отменённая уже
            // никого не набирают, и отбор по статусу вернуть их в выдачу не
            // может. У себя в «Моих играх» мастер и игроки их видят — там они
            // нужны.
            predicates.add(criteriaBuilder.equal(root.get("status"), GameStatus.OPEN));

            addValues(predicates, root, criteriaBuilder, "system", filter.systems(), false);
            addValues(predicates, root, criteriaBuilder, "system", filter.excludedSystems(), true);
            addGenres(predicates, root, query, criteriaBuilder, filter.genres(), false);
            addGenres(predicates, root, query, criteriaBuilder, filter.excludedGenres(), true);
            addValues(predicates, root, criteriaBuilder, "type", filter.types(), false);
            addValues(predicates, root, criteriaBuilder, "type", filter.excludedTypes(), true);
            addValues(predicates, root, criteriaBuilder, "durationType", filter.durationTypes(), false);
            addValues(predicates, root, criteriaBuilder, "durationType", filter.excludedDurationTypes(), true);
            addValues(predicates, root, criteriaBuilder, "costType", filter.costTypes(), false);
            addValues(predicates, root, criteriaBuilder, "costType", filter.excludedCostTypes(), true);
            addValues(predicates, root, criteriaBuilder, "status", filter.statuses(), false);
            addValues(predicates, root, criteriaBuilder, "status", filter.excludedStatuses(), true);
            addCities(predicates, root, criteriaBuilder, filter.cities(), false);
            addCities(predicates, root, criteriaBuilder, filter.excludedCities(), true);

            if (filter.crossplayAllowed() != null) {
                predicates.add(criteriaBuilder.equal(root.get("crossplayAllowed"), filter.crossplayAllowed()));
            }
            if (filter.minAge() != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("minAge"), filter.minAge()));
            }
            if (filter.maxAge() != null) {
                predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("maxAge"), filter.maxAge()));
            }

            addScheduleDays(predicates, root, criteriaBuilder, filter.scheduleDays());
            addScheduleTime(
                    predicates, root, criteriaBuilder, filter.scheduleTimeFrom(), filter.scheduleTimeTo());

            if (Boolean.TRUE.equals(filter.favorite())) {
                // Гостю отмечать нечем, и подставлять ему чужие отметки не из
                // чего: пустое условие честнее молчаливого показа всей выдачи.
                predicates.add(viewerId == null
                        ? criteriaBuilder.disjunction()
                        : isFavorite(root, query, criteriaBuilder, viewerId));
            }

            // Закрытый набор из поиска уходит: мастер уже собрал группу, и
            // заявку в неё всё равно не примут. В «Моих играх» такая игра
            // остаётся — там она нужна и мастеру, и принятым игрокам.
            predicates.add(criteriaBuilder.isFalse(root.get("recruitmentClosed")));
            predicates.add(hasFreeSeat(root, query, criteriaBuilder));

            if (filter.maxFreeSeats() != null) {
                predicates.add(seatsLeftAtMost(
                        root, query, criteriaBuilder, "maxPlayers", filter.maxFreeSeats()));
            }
            if (filter.maxSeatsToStart() != null) {
                predicates.add(seatsLeftAtMost(
                        root, query, criteriaBuilder, "playersToStart", filter.maxSeatsToStart()));
            }

            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Подзапрос: отметил ли смотрящий эту игру.
     *
     * Отметка не даёт игре ни видимости, ни места в выдаче сверх общих
     * правил — она только сужает её. Отложенная игра, у которой собрался
     * стол, из поиска всё равно уходит; такую ищут во вкладке избранного,
     * где отбора по свободным местам нет.
     */
    private static Predicate isFavorite(
            Root<Game> root,
            CriteriaQuery<?> query,
            CriteriaBuilder criteriaBuilder,
            UUID viewerId
    ) {
        Subquery<UUID> favorites = query.subquery(UUID.class);
        Root<FavoriteGame> favorite = favorites.from(FavoriteGame.class);

        favorites.select(favorite.get("gameId"))
                .where(criteriaBuilder.and(
                        criteriaBuilder.equal(favorite.get("gameId"), root.get("id")),
                        criteriaBuilder.equal(favorite.get("ownerId"), viewerId)));

        return criteriaBuilder.exists(favorites);
    }

    /**
     * В поиске остаются только игры со свободным местом.
     *
     * Собранный стол искать незачем: заявку туда всё равно не примут. У себя
     * в «Моих играх» такая игра остаётся — там она нужна и мастеру, и тем,
     * кого уже взяли.
     */
    private static Predicate hasFreeSeat(
            Root<Game> root,
            CriteriaQuery<?> query,
            CriteriaBuilder criteriaBuilder
    ) {
        return criteriaBuilder.lessThan(
                takenSeats(root, query, criteriaBuilder),
                root.get("maxPlayers").as(Long.class));
    }

    /**
     * Оставляет игры, которым до порога {@code threshold} осталось не больше
     * {@code seats} мест.
     *
     * Порогом служит либо {@code maxPlayers} — тогда считаются свободные
     * места, либо {@code playersToStart} — тогда те, без которых мастер не
     * начнёт. Условие «порог − занято ≤ seats» перевёрнуто в «занято ≥ порог −
     * seats»: так подзапрос по заявкам остаётся одной частью сравнения, а не
     * слагаемым в арифметике над ним.
     *
     * Игру, набравшую больше порога, условие не выбрасывает: у неё осталось
     * отрицательное число мест, а это всё ещё «не больше seats». Для
     * {@code playersToStart} это и нужно — стол сверх минимума собран тем
     * более.
     */
    private static Predicate seatsLeftAtMost(
            Root<Game> root,
            CriteriaQuery<?> query,
            CriteriaBuilder criteriaBuilder,
            String threshold,
            int seats
    ) {
        return criteriaBuilder.greaterThanOrEqualTo(
                takenSeats(root, query, criteriaBuilder),
                criteriaBuilder.diff(root.get(threshold).as(Long.class), (long) seats));
    }

    /**
     * Подзапрос: сколько мест игры занято.
     *
     * Место занимает поданная заявка, а не только принятая: пока мастер
     * думает, оно не свободно.
     *
     * Каждому условию нужен свой экземпляр подзапроса, поэтому он собирается
     * заново на каждый вызов.
     */
    private static Subquery<Long> takenSeats(
            Root<Game> root,
            CriteriaQuery<?> query,
            CriteriaBuilder criteriaBuilder
    ) {
        Subquery<Long> taken = query.subquery(Long.class);
        Root<GameRegistration> registration = taken.from(GameRegistration.class);

        taken.select(criteriaBuilder.count(registration))
                .where(criteriaBuilder.and(
                        criteriaBuilder.equal(registration.get("gameId"), root.get("id")),
                        criteriaBuilder.notEqual(
                                registration.get("status"), RegistrationStatus.REJECTED)));

        return taken;
    }

    /**
     * Отбор по жанрам: игра подходит, если у неё есть хотя бы один из жанров
     * списка или, когда в наборе есть {@link Genre#HOMEBREW}, свой жанр.
     *
     * Жанры проверяются подзапросом {@code exists}, а не соединением с корнем:
     * соединение размножило бы строки игры с несколькими жанрами и сбило бы
     * подсчёт страниц.
     *
     * @param values Названия жанров, уже приведённые к ключу справочника.
     */
    private static void addGenres(
            List<Predicate> predicates,
            Root<Game> root,
            CriteriaQuery<?> query,
            CriteriaBuilder criteriaBuilder,
            Set<String> values,
            boolean excluded
    ) {
        if (values.isEmpty()) {
            return;
        }

        Set<String> names = values.stream()
                .filter(value -> !Genre.HOMEBREW.equals(value))
                .collect(Collectors.toSet());
        List<Predicate> matches = new ArrayList<>();
        if (!names.isEmpty()) {
            matches.add(hasAnyGenre(root, query, criteriaBuilder, names));
        }
        if (values.contains(Genre.HOMEBREW)) {
            matches.add(criteriaBuilder.isNotNull(root.get("customGenre")));
        }

        Predicate matchesAny = criteriaBuilder.or(matches.toArray(Predicate[]::new));
        predicates.add(excluded ? criteriaBuilder.not(matchesAny) : matchesAny);
    }

    /** Подзапрос: есть ли у игры жанр из набора. */
    private static Predicate hasAnyGenre(
            Root<Game> root,
            CriteriaQuery<?> query,
            CriteriaBuilder criteriaBuilder,
            Set<String> normalizedNames
    ) {
        Subquery<UUID> tagged = query.subquery(UUID.class);
        Root<Game> game = tagged.from(Game.class);
        Join<Game, Genre> genre = game.join("genres");

        tagged.select(game.get("id"))
                .where(criteriaBuilder.and(
                        criteriaBuilder.equal(game.get("id"), root.get("id")),
                        genre.get("normalizedName").in(normalizedNames)));

        return criteriaBuilder.exists(tagged);
    }

    private static void addValues(
            List<Predicate> predicates,
            Root<Game> root,
            CriteriaBuilder criteriaBuilder,
            String attribute,
            Set<?> values,
            boolean excluded
    ) {
        if (values.isEmpty()) {
            return;
        }
        Predicate matches = root.get(attribute).in(values);
        predicates.add(excluded ? criteriaBuilder.not(matches) : matches);
    }

    /** Игра подходит, если собирается ежедневно или хотя бы в один из дней. */
    private static void addScheduleDays(
            List<Predicate> predicates,
            Root<Game> root,
            CriteriaBuilder criteriaBuilder,
            Set<DayOfWeek> days
    ) {
        if (days.isEmpty()) {
            return;
        }

        List<Predicate> matches = new ArrayList<>();
        matches.add(criteriaBuilder.equal(root.get("scheduleFrequency"), GameScheduleFrequency.DAILY));
        for (DayOfWeek day : days) {
            matches.add(criteriaBuilder.isMember(day, root.<Set<DayOfWeek>>get("scheduleDays")));
        }
        predicates.add(criteriaBuilder.or(matches.toArray(Predicate[]::new)));
    }

    /**
     * Отбор по обычному времени начала. Игра без времени не проходит: сравнение
     * с пустым значением ложно.
     */
    private static void addScheduleTime(
            List<Predicate> predicates,
            Root<Game> root,
            CriteriaBuilder criteriaBuilder,
            LocalTime from,
            LocalTime to
    ) {
        List<Predicate> bounds = new ArrayList<>();
        if (from != null) {
            bounds.add(criteriaBuilder.greaterThanOrEqualTo(root.get("scheduleTime"), from));
        }
        if (to != null) {
            bounds.add(criteriaBuilder.lessThanOrEqualTo(root.get("scheduleTime"), to));
        }
        if (bounds.isEmpty()) {
            return;
        }

        // Промежуток через полночь — это «не раньше начала или не позже конца».
        boolean crossesMidnight = from != null && to != null && from.isAfter(to);
        Predicate[] conditions = bounds.toArray(Predicate[]::new);
        predicates.add(crossesMidnight ? criteriaBuilder.or(conditions) : criteriaBuilder.and(conditions));
    }

    private static void addCities(
            List<Predicate> predicates,
            Root<Game> root,
            CriteriaBuilder criteriaBuilder,
            Set<String> cities,
            boolean excluded
    ) {
        if (cities.isEmpty()) {
            return;
        }
        Path<String> city = root.get("city");
        Predicate matches = criteriaBuilder.lower(city).in(cities);
        predicates.add(excluded
                ? criteriaBuilder.or(criteriaBuilder.isNull(city), criteriaBuilder.not(matches))
                : matches);
    }
}
