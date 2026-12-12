package club.ttg.findgame.registration.api;

import java.util.UUID;

/**
 * Ссылка быстрого входа глазами мастера.
 *
 * @param code Код ссылки; {@code null} — ссылка выключена.
 */
public record GameJoinLinkResponse(UUID code) {
}
