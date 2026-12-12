package club.ttg.findgame.invitation.api;

import club.ttg.findgame.invitation.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Приглашение глазами мастера.
 *
 * @param playerId Приглашённый по нику или ответивший по письму; пусто, пока
 *                 на письмо не ответили.
 * @param email Адрес письма; пусто у приглашения по нику.
 */
public record GameInvitationResponse(
        UUID id,
        UUID gameId,
        UUID playerId,
        String email,
        InvitationStatus status,
        Instant createdAt,
        Instant respondedAt
) {
}
