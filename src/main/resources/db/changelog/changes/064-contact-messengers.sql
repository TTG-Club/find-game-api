--liquibase formatted sql

--changeset ttg:064-contact-messengers
-- Мессенджеры, через которые мастер готов связаться с игроком, и контакты
-- игрока в заявке: если мастер выбрал мессенджеры, игрок указывает хотя бы один.
CREATE TABLE game_contact_messengers
(
    game_id   UUID        NOT NULL,
    messenger VARCHAR(20) NOT NULL,

    CONSTRAINT pk_game_contact_messengers PRIMARY KEY (game_id, messenger),
    CONSTRAINT fk_game_contact_messengers_game FOREIGN KEY (game_id) REFERENCES games (id) ON DELETE CASCADE
);

CREATE TABLE game_registration_contacts
(
    registration_id UUID         NOT NULL,
    messenger       VARCHAR(20)  NOT NULL,
    contact         VARCHAR(200) NOT NULL,

    CONSTRAINT pk_game_registration_contacts PRIMARY KEY (registration_id, messenger),
    CONSTRAINT fk_game_registration_contacts_registration
        FOREIGN KEY (registration_id) REFERENCES game_registrations (id) ON DELETE CASCADE,
    CONSTRAINT ck_game_registration_contacts_not_blank CHECK (LENGTH(BTRIM(contact)) > 0)
);

--rollback DROP TABLE game_registration_contacts;
--rollback DROP TABLE game_contact_messengers;
