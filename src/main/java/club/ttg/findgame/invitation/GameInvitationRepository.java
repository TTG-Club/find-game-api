package club.ttg.findgame.invitation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GameInvitationRepository extends JpaRepository<GameInvitation, UUID> {

    List<GameInvitation> findAllByGameIdOrderByCreatedAtDesc(UUID gameId);

    Optional<GameInvitation> findByIdAndGameId(UUID id, UUID gameId);

    Optional<GameInvitation> findFirstByGameIdAndPlayerIdAndStatus(
            UUID gameId, UUID playerId, InvitationStatus status);

    Optional<GameInvitation> findByToken(UUID token);

    boolean existsByGameIdAndPlayerIdAndStatus(UUID gameId, UUID playerId, InvitationStatus status);

    boolean existsByGameIdAndEmailAndStatus(UUID gameId, String email, InvitationStatus status);

    /** Адреса, с которых отказались от приглашения в игру. */
    @Query("""
            select distinct invitation.email from GameInvitation invitation
            where invitation.gameId = :gameId
              and invitation.email is not null
              and invitation.status = club.ttg.findgame.invitation.InvitationStatus.DECLINED
            """)
    List<String> findDeclinedEmails(@Param("gameId") UUID gameId);

    /** Игроки сайта, отказавшиеся от приглашения в игру. */
    @Query("""
            select distinct invitation.playerId from GameInvitation invitation
            where invitation.gameId = :gameId
              and invitation.playerId is not null
              and invitation.status = club.ttg.findgame.invitation.InvitationStatus.DECLINED
            """)
    List<UUID> findDeclinedPlayerIds(@Param("gameId") UUID gameId);

    /** Неотвеченные приглашения: каждое держит место в составе. */
    long countByGameIdAndStatus(UUID gameId, InvitationStatus status);

    /**
     * Неотвеченные приглашения сразу по странице каталога — к местам,
     * занятым заявками, они добавляются одним запросом.
     */
    @Query("""
            select invitation.gameId as gameId, count(invitation) as pendingCount
            from GameInvitation invitation
            where invitation.gameId in :gameIds
              and invitation.status = club.ttg.findgame.invitation.InvitationStatus.PENDING
            group by invitation.gameId
            """)
    List<PendingInvitationCount> countPendingByGame(@Param("gameIds") Collection<UUID> gameIds);
}
