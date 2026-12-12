package club.ttg.findgame.invitation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Приглашение мастера в игру.
 *
 * Пока на него не ответили, оно занимает место в составе наравне с поданной
 * заявкой. Зовут либо по нику — тогда игрок известен сразу, — либо по почте:
 * тогда игрок проставляется, когда он отвечает по ссылке из письма.
 */
@Entity
@Table(name = "game_invitations")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameInvitation {

    @Id
    private UUID id;

    @Column(name = "game_id", nullable = false)
    private UUID gameId;

    @Column(name = "player_id")
    private UUID playerId;

    @Column(length = 320)
    private String email;

    @Column(nullable = false, unique = true)
    private UUID token;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvitationStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    /** Приглашение игрока сайта по нику. */
    public static GameInvitation forPlayer(UUID gameId, UUID playerId) {
        GameInvitation invitation = pending(gameId);
        invitation.playerId = playerId;

        return invitation;
    }

    /** Приглашение по почте: учётная запись адресата неизвестна. */
    public static GameInvitation forEmail(UUID gameId, String email) {
        GameInvitation invitation = pending(gameId);
        invitation.email = email;

        return invitation;
    }

    /** Ждёт ли приглашение ответа. */
    public boolean isPending() {
        return status == InvitationStatus.PENDING;
    }

    /** Закрывает приглашение ответом или отзывом. */
    public void close(InvitationStatus result) {
        status = result;
        respondedAt = Instant.now();
    }

    private static GameInvitation pending(UUID gameId) {
        GameInvitation invitation = new GameInvitation();
        invitation.gameId = gameId;
        invitation.token = UUID.randomUUID();
        invitation.status = InvitationStatus.PENDING;

        return invitation;
    }

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
