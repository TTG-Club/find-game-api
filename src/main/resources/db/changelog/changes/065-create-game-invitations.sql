--liquibase formatted sql

--changeset ttg:065-create-game-invitations
-- Приглашения мастера в свою игру: по почте или по нику на сайте.
--
-- Неотвеченное приглашение занимает место в составе так же, как поданная
-- заявка: мастер зовёт ровно столько людей, сколько у него свободных мест, и
-- место не должно уйти постороннему, пока приглашённый думает. Согласие
-- превращает приглашение в заявку, отказ или отзыв мастером место освобождает.
--
-- Приглашённого по почте сервис не знает: учётной записи у него может и не
-- быть. Его находят по токену из письма, а игрок проставляется, когда он
-- отвечает уже со своей учётной записи.
create table game_invitations
(
    id           uuid         not null,
    game_id      uuid         not null references games (id),
    -- Кого позвали по нику; у приглашения по почте — тот, кто ответил.
    player_id    uuid,
    -- Адрес, на который ушло письмо, в нижнем регистре; пусто у приглашения по нику.
    email        varchar(320),
    -- Секрет ссылки из письма: по нему отвечают, не зная идентификатора игрока.
    token        uuid         not null,
    status       varchar(20)  not null,
    created_at   timestamptz  not null,
    responded_at timestamptz,

    constraint pk_game_invitations primary key (id),
    constraint uq_game_invitations_token unique (token),
    constraint ck_game_invitations_target check (player_id is not null or email is not null)
);

create index idx_game_invitations_game on game_invitations (game_id, created_at desc);

-- Одного человека в одну игру зовут один раз, пока он не ответил.
create unique index uq_game_invitations_pending_player
    on game_invitations (game_id, player_id) where status = 'PENDING' and player_id is not null;
create unique index uq_game_invitations_pending_email
    on game_invitations (game_id, email) where status = 'PENDING' and email is not null;

--rollback drop table game_invitations;
