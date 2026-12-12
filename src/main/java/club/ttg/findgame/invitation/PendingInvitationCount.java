package club.ttg.findgame.invitation;

import java.util.UUID;

/** Сколько неотвеченных приглашений в игре. Проекция группового запроса. */
public interface PendingInvitationCount {

    UUID getGameId();

    long getPendingCount();
}
