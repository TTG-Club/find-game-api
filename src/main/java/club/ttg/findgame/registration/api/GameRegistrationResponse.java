package club.ttg.findgame.registration.api;

import club.ttg.findgame.game.ContactMessenger;
import club.ttg.findgame.registration.RegistrationStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record GameRegistrationResponse(
        UUID id,
        UUID gameId,
        UUID playerId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String characterSheetUrl,
        @JsonInclude(JsonInclude.Include.NON_NULL) String characterName,
        RegistrationStatus status,
        @JsonInclude(JsonInclude.Include.NON_NULL) String rejectionReason,
        Instant createdAt,
        Instant updatedAt,
        /** Как связаться с игроком. Заявку видят только сам игрок и мастер игры. */
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<ContactMessenger, String> contacts
) {
}
