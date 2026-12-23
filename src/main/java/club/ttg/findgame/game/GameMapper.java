package club.ttg.findgame.game;

import club.ttg.findgame.game.api.CreateGameRequest;
import club.ttg.findgame.game.api.GameResponse;
import club.ttg.findgame.game.api.GameSchedule;
import club.ttg.findgame.game.api.UpdateGameRequest;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.ReportingPolicy;

import java.util.Set;
import java.util.TreeSet;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface GameMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "masterId", ignore = true)
    @Mapping(target = "inviteCode", ignore = true)
    @Mapping(target = "joinCode", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "recruitmentClosed", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "listPositionAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "deletedAt", ignore = true)
    @Mapping(target = "deletionReason", ignore = true)
    @Mapping(target = "lastActivityAt", ignore = true)
    @Mapping(target = "autoCancelAt", ignore = true)
    @Mapping(target = "genres", ignore = true)
    @Mapping(target = "customSystem", ignore = true)
    @Mapping(target = "customGenre", ignore = true)
    // Расписание сервис проверяет и переносит сам.
    @Mapping(target = "scheduleFrequency", ignore = true)
    @Mapping(target = "scheduleDays", ignore = true)
    @Mapping(target = "scheduleTime", ignore = true)
    @Mapping(
            target = "crossplayAllowed",
            expression = "java(Boolean.TRUE.equals(request.crossplayAllowed()))"
    )
    @Mapping(
            target = "requiresCompletePlayerProfile",
            expression = "java(Boolean.TRUE.equals(request.requiresCompletePlayerProfile()))"
    )
    Game toEntity(CreateGameRequest request);

    /**
     * Переносит правки в существующую игру. Владение, статус, код приглашения
     * и отметки времени редактированием не управляются: их ведёт сервис.
     */
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "masterId", ignore = true)
    @Mapping(target = "inviteCode", ignore = true)
    @Mapping(target = "joinCode", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "recruitmentClosed", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "listPositionAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "deletedAt", ignore = true)
    @Mapping(target = "deletionReason", ignore = true)
    @Mapping(target = "lastActivityAt", ignore = true)
    @Mapping(target = "autoCancelAt", ignore = true)
    @Mapping(target = "onlinePlatform", ignore = true)
    @Mapping(target = "requiresCompletePlayerProfile", ignore = true)
    // Старый клиент поле не присылает: сервис сохраняет выбранные мессенджеры.
    @Mapping(target = "contactMessengers", ignore = true)
    @Mapping(target = "genres", ignore = true)
    @Mapping(target = "customSystem", ignore = true)
    @Mapping(target = "customGenre", ignore = true)
    // Расписание сервис проверяет и переносит сам.
    @Mapping(target = "scheduleFrequency", ignore = true)
    @Mapping(target = "scheduleDays", ignore = true)
    @Mapping(target = "scheduleTime", ignore = true)
    // Цену по умолчанию сервис сверяет с платностью и старыми клиентами сам.
    @Mapping(target = "priceAmount", ignore = true)
    @Mapping(target = "priceCurrency", ignore = true)
    @Mapping(target = "paymentType", ignore = true)
    @Mapping(
            target = "crossplayAllowed",
            expression = "java(Boolean.TRUE.equals(request.crossplayAllowed()))"
    )
    void updateEntity(@MappingTarget Game game, UpdateGameRequest request);

    /**
     * Число занятых мест в самой игре не хранится: оно выводится из заявок,
     * поэтому приходит отдельным параметром.
     */
    @Mapping(target = "nextSession", ignore = true)
    @Mapping(target = "myRegistrationStatus", ignore = true)
    @Mapping(target = "genres", source = "game.genres")
    @Mapping(target = "schedule", expression = "java(toSchedule(game))")
    @Mapping(
            target = "hasVirtualTable",
            expression = "java(game.getVirtualTableUrl() != null && !game.getVirtualTableUrl().isBlank())"
    )
    GameResponse toResponse(Game game, int takenSeats, int approvedSeats);

    /** Расписание с днями в порядке недели; {@code null} — не указано. */
    default GameSchedule toSchedule(Game game) {
        if (game.getScheduleFrequency() == null) {
            return null;
        }
        return new GameSchedule(
                game.getScheduleFrequency(), new TreeSet<>(game.getScheduleDays()), game.getScheduleTime());
    }

    default Set<String> mapGenres(Set<Genre> genres) {
        return genres.stream().map(Genre::getName)
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
    }
}
