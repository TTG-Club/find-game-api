package club.ttg.findgame.notification;

/** О чём уведомление. Текст собирает интерфейс — здесь только повод. */
public enum NotificationType {

    /** Игрок подал заявку в сессию игры мастера. */
    REGISTRATION_SUBMITTED,

    /** Мастер принял заявку игрока. */
    REGISTRATION_APPROVED,

    /** Мастер отказал по заявке. */
    REGISTRATION_REJECTED,

    /** Игрок отозвал заявку или вышел из состава сам. */
    REGISTRATION_WITHDRAWN,

    /** Мастер исключил принятого игрока из игры. */
    PLAYER_REMOVED,

    /** В игре назначена новая встреча. */
    SESSION_SCHEDULED,

    /** Мастер перенёс встречу на другое время. */
    SESSION_RESCHEDULED,

    /** Сессия началась. */
    SESSION_STARTED,

    /** Сессия завершилась. */
    SESSION_COMPLETED,

    /** Сессия отменена. */
    SESSION_CANCELLED,

    /** Игра завершена: мастер отыграл её до конца. */
    GAME_CLOSED,

    /** Игра отменена: она не состоялась. */
    GAME_CANCELLED,

    /**
     * Мастер давно ничего не делал в игре: актуальна ли она ещё? Без ответа
     * игра отменится сама; срок приходит в message.
     */
    GAME_INACTIVITY_WARNING,

    /** Мастер не ответил на вопрос об актуальности, и игра отменилась сама. */
    GAME_CANCELLED_FOR_INACTIVITY,

    /** Игра скрыта модератором; пояснение приходит в message. */
    GAME_HIDDEN_BY_MODERATOR,

    /** Отмеченный мастер объявил новую игру. */
    MASTER_PUBLISHED_GAME,

    /** Мастер зовёт отмеченного игрока в свою игру. */
    GAME_INVITE,

    /** Пора оценить тех, с кем играл: мастера или игроков игры. */
    REVIEW_REQUESTED,

    /**
     * Мастер приглашает игрока в игру и держит для него место: нужно
     * согласиться или отказаться.
     */
    GAME_INVITATION_RECEIVED,

    /** Приглашённый согласился и вошёл в состав; в message — адрес письма, если звали по почте. */
    GAME_INVITATION_ACCEPTED,

    /** Приглашённый отказался, место свободно; в message — адрес письма, если звали по почте. */
    GAME_INVITATION_DECLINED
}
