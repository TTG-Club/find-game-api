--liquibase formatted sql

--changeset ttg:067-add-game-schedule
-- Обычное расписание игры для объявления: периодичность, дни недели и время
-- начала по Москве. У игр, заведённых раньше, расписание не указано.
alter table games add column schedule_frequency varchar(20);
alter table games add column schedule_time time;
alter table games add constraint chk_games_schedule_time
    check (schedule_time is null or schedule_frequency is not null);

create table game_schedule_days
(
    game_id     uuid        not null,
    day_of_week varchar(10) not null,

    constraint pk_game_schedule_days primary key (game_id, day_of_week),
    constraint fk_game_schedule_days_game foreign key (game_id) references games (id) on delete cascade
);

--rollback drop table game_schedule_days;
--rollback alter table games drop constraint chk_games_schedule_time;
--rollback alter table games drop column schedule_time;
--rollback alter table games drop column schedule_frequency;
