package club.ttg.findgame.game;

import jakarta.persistence.Column;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import club.ttg.findgame.session.SessionPaymentType;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "games")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Game {

    @Id
    private UUID id;

    @Column(name = "master_id", nullable = false)
    private UUID masterId;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(name = "game_system", nullable = false, length = 30)
    private String system;

    /** Название своей системы. Есть только у {@link GameSystem#HOMEBREW}. */
    @Column(name = "custom_system", length = 120)
    private String customSystem;

    @Column(name = "image_url", length = 2048)
    private String imageUrl;

    @Column(name = "virtual_table_url", length = 2048)
    private String virtualTableUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "online_platform", length = 32)
    private GameOnlinePlatform onlinePlatform;

    /** Разговор с мастером: открыт всем, кто смотрит объявление. */
    @Column(name = "master_chat_url", length = 2048)
    private String masterChatUrl;

    /** Чат самой игры: его видят только принятые игроки. */
    @Column(name = "game_chat_url", length = 2048)
    private String gameChatUrl;

    /**
     * Мастер закрыл набор досрочно: группа собрана, новые заявки не нужны.
     * Полный стол закрывается сам — там просто нет свободного места.
     */
    @Column(name = "recruitment_closed", nullable = false)
    private boolean recruitmentClosed;

    @ManyToMany
    @JoinTable(
            name = "game_genres",
            joinColumns = @JoinColumn(name = "game_id"),
            inverseJoinColumns = @JoinColumn(name = "genre_id")
    )
    private Set<Genre> genres = new LinkedHashSet<>();

    /** Жанр, которого нет в списке: мастер пишет его сам. */
    @Column(name = "custom_genre", length = 100)
    private String customGenre;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(nullable = false, columnDefinition = "text")
    private String requirements;

    @ElementCollection
    @CollectionTable(name = "game_allowed_sources", joinColumns = @JoinColumn(name = "game_id"))
    @Column(name = "source", nullable = false, length = 120)
    private Set<String> allowedSources = new LinkedHashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "game_type", nullable = false, length = 20)
    private GameType type;

    @Column(length = 120)
    private String city;

    /** Где именно собираются: клуб, антикафе, чей-то стол. Только у офлайна. */
    @Column(length = 300)
    private String venue;

    @Column(name = "players_to_start", nullable = false)
    private int playersToStart;

    @Column(name = "max_players", nullable = false)
    private int maxPlayers;

    @Column(name = "min_age")
    private Integer minAge;

    @Column(name = "max_age")
    private Integer maxAge;

    @Column(name = "starting_level", nullable = false)
    private int startingLevel;

    @Column(name = "crossplay_allowed", nullable = false)
    private boolean crossplayAllowed;

    @Column(name = "requires_complete_player_profile", nullable = false)
    private boolean requiresCompletePlayerProfile;

    /**
     * Мессенджеры, через которые мастер готов связаться с игроком. Когда они
     * выбраны, игрок указывает в заявке хотя бы один из них.
     */
    @ElementCollection
    @CollectionTable(name = "game_contact_messengers", joinColumns = @JoinColumn(name = "game_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "messenger", nullable = false, length = 20)
    private Set<ContactMessenger> contactMessengers = new LinkedHashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private GameStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "duration_type", nullable = false, length = 20)
    private GameDurationType durationType;

    /** Как часто собирается игра; {@code null} — мастер расписание не указал. */
    @Enumerated(EnumType.STRING)
    @Column(name = "schedule_frequency", length = 20)
    private GameScheduleFrequency scheduleFrequency;

    @ElementCollection
    @CollectionTable(name = "game_schedule_days", joinColumns = @JoinColumn(name = "game_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "day_of_week", nullable = false, length = 10)
    private Set<DayOfWeek> scheduleDays = new LinkedHashSet<>();

    /** Обычное время начала по Москве. */
    @Column(name = "schedule_time")
    private LocalTime scheduleTime;

    @Enumerated(EnumType.STRING)
    @Column(name = "cost_type", nullable = false, length = 20)
    private GameCostType costType;

    /**
     * Стоимость сессии по умолчанию. Есть только у платной игры: игрок видит
     * цену до первой встречи, а сессия без своей цены берёт эту.
     */
    @Column(name = "price_amount", precision = 12, scale = 2)
    private BigDecimal priceAmount;

    @Column(name = "price_currency", length = 3)
    private String priceCurrency;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_type", length = 20)
    private SessionPaymentType paymentType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GameVisibility visibility;

    @Column(name = "invite_code", unique = true)
    private UUID inviteCode;

    /**
     * Код ссылки быстрого входа: по ней игрок сразу попадает в состав.
     * {@code null} — ссылка выключена. Видит его только мастер.
     */
    @Column(name = "join_code", unique = true)
    private UUID joinCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "list_position_at", nullable = false)
    private Instant listPositionAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Когда мастер последний раз что-то делал в игре: правил объявление,
     * разбирал заявки, вёл встречи. По ней находятся брошенные игры.
     */
    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    /**
     * Мастеру задан вопрос «Игра ещё актуальна?»: без ответа к этому моменту
     * игра отменяется сама. Пусто, пока вопроса нет.
     */
    @Column(name = "auto_cancel_at")
    private Instant autoCancelAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deletion_reason", length = 1000)
    private String deletionReason;

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (listPositionAt == null) {
            listPositionAt = createdAt;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
        if (lastActivityAt == null) {
            lastActivityAt = now;
        }
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }

    /**
     * Отмечает действие мастера. Любое действие — уже ответ на вопрос об
     * актуальности, поэтому срок автоотмены снимается.
     */
    public void markActive(Instant now) {
        lastActivityAt = now;
        autoCancelAt = null;
    }

    public void setAllowedSources(Set<String> allowedSources) {
        this.allowedSources = allowedSources == null ? new LinkedHashSet<>() : new LinkedHashSet<>(allowedSources);
    }

    public void setContactMessengers(Set<ContactMessenger> contactMessengers) {
        this.contactMessengers = contactMessengers == null
                ? new LinkedHashSet<>() : new LinkedHashSet<>(contactMessengers);
    }

    public void setScheduleDays(Set<DayOfWeek> scheduleDays) {
        this.scheduleDays = scheduleDays == null ? new LinkedHashSet<>() : new LinkedHashSet<>(scheduleDays);
    }

    public void setGenres(Set<Genre> genres) {
        this.genres = genres == null ? new LinkedHashSet<>() : new LinkedHashSet<>(genres);
    }
}
