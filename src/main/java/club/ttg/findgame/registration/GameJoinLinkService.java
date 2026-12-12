package club.ttg.findgame.registration;

import club.ttg.findgame.game.Game;
import club.ttg.findgame.game.GameNotFoundException;
import club.ttg.findgame.game.GameRepository;
import club.ttg.findgame.registration.api.GameJoinLinkResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Ссылка быстрого входа в игру. Её видит и раздаёт только мастер: по ней
 * вошедший игрок сразу попадает в состав на свободное место, минуя заявку
 * (см. {@link GameRegistrationService#joinByLink}). Утёкшую ссылку мастер
 * заменяет новой или выключает — старая тут же перестаёт работать.
 */
@Service
public class GameJoinLinkService {

    private final GameRepository gameRepository;

    public GameJoinLinkService(GameRepository gameRepository) {
        this.gameRepository = gameRepository;
    }

    /**
     * Текущая ссылка игры.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     */
    @Transactional(readOnly = true)
    public GameJoinLinkResponse get(UUID masterId, UUID gameId) {
        Game game = gameRepository.findByIdAndDeletedAtIsNull(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireMaster(game, masterId);

        return new GameJoinLinkResponse(game.getJoinCode());
    }

    /**
     * Выпускает новую ссылку; прежняя, если была, перестаёт работать.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     */
    @Transactional
    public GameJoinLinkResponse regenerate(UUID masterId, UUID gameId) {
        Game game = ownGameForUpdate(masterId, gameId);
        game.setJoinCode(UUID.randomUUID());

        return new GameJoinLinkResponse(game.getJoinCode());
    }

    /**
     * Выключает ссылку.
     *
     * @param masterId Владелец игры из токена.
     * @param gameId Игра.
     */
    @Transactional
    public void disable(UUID masterId, UUID gameId) {
        ownGameForUpdate(masterId, gameId).setJoinCode(null);
    }

    private Game ownGameForUpdate(UUID masterId, UUID gameId) {
        Game game = gameRepository.findByIdForUpdate(gameId)
                .orElseThrow(() -> new GameNotFoundException(gameId));
        requireMaster(game, masterId);

        return game;
    }

    private static void requireMaster(Game game, UUID masterId) {
        if (!game.getMasterId().equals(masterId)) {
            throw new SessionRegistrationAccessDeniedException("Это чужая игра");
        }
    }
}
