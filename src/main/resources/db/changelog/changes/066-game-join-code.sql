--liquibase formatted sql

--changeset ttg:066-game-join-code
-- Код ссылки быстрого входа: по ней вошедший игрок сразу попадает в состав
-- на свободное место. Мастер может выпустить новую ссылку или выключить её.
ALTER TABLE games ADD COLUMN join_code UUID;
CREATE UNIQUE INDEX ux_games_join_code ON games (join_code) WHERE join_code IS NOT NULL;

--rollback DROP INDEX ux_games_join_code;
--rollback ALTER TABLE games DROP COLUMN join_code;
