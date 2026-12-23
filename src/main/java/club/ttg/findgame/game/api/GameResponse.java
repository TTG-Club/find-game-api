package club.ttg.findgame.game.api;

import club.ttg.findgame.game.ContactMessenger;
import club.ttg.findgame.game.GameCostType;
import club.ttg.findgame.game.GameDurationType;
import club.ttg.findgame.game.GameStatus;
import club.ttg.findgame.game.GameOnlinePlatform;
import club.ttg.findgame.game.GameType;
import club.ttg.findgame.game.GameVisibility;
import com.fasterxml.jackson.annotation.JsonInclude;
import club.ttg.findgame.registration.RegistrationStatus;
import club.ttg.findgame.session.SessionPaymentType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record GameResponse(
        UUID id,
        UUID masterId,
        String title,
        String system,
        String imageUrl,
        /**
         * Виртуальный стол игры. Как и чат игры, приходит только мастеру и
         * принятым игрокам: за стол садится собранная группа.
         */
        @JsonInclude(JsonInclude.Include.NON_NULL) String virtualTableUrl,
        /** Разговор с мастером: открыт всем, кто смотрит объявление. */
        String masterChatUrl,
        /**
         * Чат самой игры. Приходит только мастеру и принятым игрокам: подавший
         * заявку ещё не в группе, и разговор группы его не касается.
         */
        @JsonInclude(JsonInclude.Include.NON_NULL) String gameChatUrl,
        Set<String> genres,
        String description,
        String requirements,
        Set<String> allowedSources,
        GameType type,
        String city,
        /** Где именно собираются. Только у игр вживую. */
        String venue,
        int playersToStart,
        int maxPlayers,
        /**
         * Сколько мест занято в ближайшей предстоящей сессии. Место занимает
         * любая неотклонённая заявка, включая ещё не разобранную мастером.
         * Вместе с {@code maxPlayers} и {@code playersToStart} даёт занятость
         * мест для карточки каталога.
         */
        int takenSeats,
        /**
         * Сколько из занятых мест мастер подтвердил. Разница с
         * {@code takenSeats} — заявки, которые он ещё не разобрал.
         */
        int approvedSeats,
        Integer minAge,
        Integer maxAge,
        int startingLevel,
        boolean crossplayAllowed,
        boolean requiresCompletePlayerProfile,
        GameStatus status,
        /**
         * Мастер закрыл набор досрочно. Полный стол закрыт и без этой отметки:
         * там нет свободного места.
         */
        boolean recruitmentClosed,
        GameDurationType durationType,
        GameCostType costType,
        GameVisibility visibility,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID inviteCode,
        Instant createdAt,
        Instant listPositionAt,
        Instant updatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant deletedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String deletionReason,
        NextGameSessionResponse nextSession,
        @JsonInclude(JsonInclude.Include.NON_NULL) RegistrationStatus myRegistrationStatus,
        GameOnlinePlatform onlinePlatform,
        /** Название своей системы. Есть только при {@code system = HOMEBREW}. */
        String customSystem,
        /** Жанр, которого нет в списке, — мастер написал его сам. */
        String customGenre,
        /**
         * Мастер указал виртуальный стол. Приходит всем, даже когда саму ссылку
         * ответ не несёт: игрок заранее знает, что стол есть и откроется ему
         * после принятия.
         */
        boolean hasVirtualTable,
        /**
         * Стоимость сессии по умолчанию у платной игры. Видна и без
         * назначенных встреч; точная цена ближайшей — в {@code nextSession}.
         * Пусто у бесплатной игры и у платной, заведённой до появления цены
         * по умолчанию: там клиент пишет «Не указано».
         */
        BigDecimal priceAmount,
        String priceCurrency,
        SessionPaymentType paymentType,
        /**
         * Мастер давно ничего не делал в игре, и ему задан вопрос, актуальна
         * ли она. Без ответа к этому моменту игра отменится сама. Приходит
         * только владельцу.
         */
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant autoCancelAt,
        /**
         * Мессенджеры, один из которых игрок указывает в заявке, чтобы мастер
         * мог с ним связаться. Пусто — контакты в заявке не нужны.
         */
        Set<ContactMessenger> contactMessengers,
        /** Обычное расписание игры; {@code null} — мастер его не указал. */
        GameSchedule schedule
) {

    /**
     * Тот же ответ без кода приглашения и срока автоотмены: они принадлежат
     * только владельцу игры, а публичная выдача отдаёт игру всем.
     */
    public GameResponse copyWithoutInviteCode() {
        return new GameResponse(
                id, masterId, title, system, imageUrl, virtualTableUrl, masterChatUrl, gameChatUrl,
                genres, description, requirements,
                allowedSources, type, city, venue, playersToStart, maxPlayers, takenSeats, approvedSeats,
                minAge, maxAge, startingLevel, crossplayAllowed, requiresCompletePlayerProfile,
                status, recruitmentClosed, durationType,
                costType, visibility, null, createdAt, listPositionAt, updatedAt, deletedAt, deletionReason,
                nextSession, myRegistrationStatus, onlinePlatform, customSystem, customGenre, hasVirtualTable,
                priceAmount, priceCurrency, paymentType, null, contactMessengers, schedule);
    }

    /**
     * Тот же ответ без ссылок собранной группы — виртуального стола и чата
     * игры: они принадлежат принятым игрокам, а объявление читают все подряд.
     */
    public GameResponse copyWithoutMemberLinks() {
        return new GameResponse(
                id, masterId, title, system, imageUrl, null, masterChatUrl, null,
                genres, description, requirements,
                allowedSources, type, city, venue, playersToStart, maxPlayers, takenSeats, approvedSeats,
                minAge, maxAge, startingLevel, crossplayAllowed, requiresCompletePlayerProfile,
                status, recruitmentClosed, durationType,
                costType, visibility, inviteCode, createdAt, listPositionAt, updatedAt, deletedAt, deletionReason,
                nextSession, myRegistrationStatus, onlinePlatform, customSystem, customGenre, hasVirtualTable,
                priceAmount, priceCurrency, paymentType, autoCancelAt, contactMessengers, schedule);
    }

    /** Дополняет карточку сведениями, загруженными одним запросом на всю страницу. */
    public GameResponse withOverview(NextGameSessionResponse session, RegistrationStatus registrationStatus) {
        return new GameResponse(
                id, masterId, title, system, imageUrl, virtualTableUrl, masterChatUrl, gameChatUrl,
                genres, description, requirements,
                allowedSources, type, city, venue, playersToStart, maxPlayers, takenSeats, approvedSeats,
                minAge, maxAge, startingLevel, crossplayAllowed, requiresCompletePlayerProfile,
                status, recruitmentClosed, durationType,
                costType, visibility, inviteCode, createdAt, listPositionAt, updatedAt, deletedAt, deletionReason,
                session, registrationStatus, onlinePlatform, customSystem, customGenre, hasVirtualTable,
                priceAmount, priceCurrency, paymentType, autoCancelAt, contactMessengers, schedule);
    }
}
