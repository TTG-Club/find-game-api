package club.ttg.findgame.game;

/** Как часто собирается игра. */
public enum GameScheduleFrequency {
    DAILY,
    WEEKLY,
    BIWEEKLY,
    MONTHLY;

    /** Дни недели имеют смысл только у недельного ритма. */
    public boolean allowsDaysOfWeek() {
        return this == WEEKLY || this == BIWEEKLY;
    }
}
