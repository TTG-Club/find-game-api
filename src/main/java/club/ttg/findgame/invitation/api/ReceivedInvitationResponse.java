package club.ttg.findgame.invitation.api;

import club.ttg.findgame.invitation.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Приглашение глазами приглашённого.
 *
 * @param inviteCode Код приватной игры: позванному его страница открыта.
 *                   Пусто у публичной игры.
 * @param byEmail Позвали письмом: отвечать нужно с токеном из ссылки.
 */
public record ReceivedInvitationResponse(
        UUID id,
        UUID gameId,
        String gameTitle,
        UUID masterId,
        UUID inviteCode,
        InvitationStatus status,
        boolean byEmail,
        Instant createdAt
) {
}
