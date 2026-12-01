package club.ttg.findgame.game;

/**
 * Мессенджер, через который мастер связывается с игроком. Мастер выбирает в
 * игре нужные ему, а игрок в заявке указывает хотя бы один из них.
 */
public enum ContactMessenger {
    VK,
    TELEGRAM,
    DISCORD,
    MIR;

    /** Название для сообщений игроку. */
    public String title() {
        return switch (this) {
            case VK -> "ВКонтакте";
            case TELEGRAM -> "Telegram";
            case DISCORD -> "Discord";
            case MIR -> "Мир";
        };
    }
}
