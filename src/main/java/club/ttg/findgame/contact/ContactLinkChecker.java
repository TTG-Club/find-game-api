package club.ttg.findgame.contact;

import club.ttg.findgame.config.ContactCheckProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Проверяет, что по ссылке мастера кто-то есть: профиль, канал или приглашение
 * Telegram, приглашение Discord. Кому принадлежит контакт, проверка не знает.
 *
 * Отказывает только при ясном ответе «такого нет». Незнакомая ссылка, сбой,
 * ограничение частоты и недоступность мессенджера игру не задерживают.
 *
 * Запросы идут только на адреса из настроек: из ссылки берётся один ник или код
 * приглашения, поэтому увести сервис на чужой или внутренний адрес нельзя.
 */
@Slf4j
@Component
public class ContactLinkChecker {

    private static final Set<String> TELEGRAM_HOSTS = Set.of("t.me", "telegram.me");
    private static final Set<String> DISCORD_HOSTS = Set.of("discord.com", "discordapp.com");
    private static final String DISCORD_SHORT_HOST = "discord.gg";

    private static final Pattern TELEGRAM_NAME = Pattern.compile("/([A-Za-z][A-Za-z0-9_]{3,31})/?");
    // Плюс с одними цифрами — номер телефона, а не приглашение.
    private static final Pattern TELEGRAM_INVITE =
            Pattern.compile("/(?:\\+(?![0-9]+/?$)|joinchat/)([A-Za-z0-9_-]{8,64})/?");
    /** Служебные разделы t.me, похожие на ник. */
    private static final Set<String> TELEGRAM_RESERVED = Set.of(
            "share", "proxy", "socks", "login", "joinchat", "addlist", "addstickers", "addemoji", "addtheme",
            "setlanguage", "confirmphone", "contact", "invoice", "boost", "giftcode");

    private static final Pattern DISCORD_INVITE = Pattern.compile("/invite/([A-Za-z0-9-]{2,64})/?");
    private static final Pattern DISCORD_SHORT_INVITE = Pattern.compile("/([A-Za-z0-9-]{2,64})/?");
    /** Код Discord «Unknown Invite»: просто 404 мог бы ответить и прокси. */
    private static final Pattern DISCORD_UNKNOWN_INVITE = Pattern.compile("\"code\"\\s*:\\s*10006\\b");

    private final RestClient restClient;
    private final boolean enabled;
    private final String telegramUrl;
    private final String discordUrl;

    public ContactLinkChecker(RestClient contactCheckRestClient, ContactCheckProperties properties) {
        this.restClient = contactCheckRestClient;
        this.enabled = properties.isEnabled();
        this.telegramUrl = withoutTrailingSlash(properties.getTelegramUrl());
        this.discordUrl = withoutTrailingSlash(properties.getDiscordUrl());
    }

    /**
     * Точно ли по ссылке никого нет.
     *
     * @param link Ссылка мастера.
     * @return {@code true} — мессенджер ответил, что такого контакта нет;
     * {@code false} — контакт есть либо проверить его не удалось.
     */
    public boolean isMissing(String link) {
        if (!enabled || link == null) {
            return false;
        }

        URI uri;
        try {
            uri = URI.create(link.strip());
        } catch (IllegalArgumentException exception) {
            return false;
        }
        if (uri.getHost() == null || uri.getPath() == null) {
            return false;
        }

        String host = uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        String path = uri.getPath();
        try {
            if (TELEGRAM_HOSTS.contains(host)) {
                return isTelegramMissing(path);
            }
            if (DISCORD_SHORT_HOST.equals(host)) {
                return isDiscordInviteMissing(DISCORD_SHORT_INVITE.matcher(path));
            }
            if (DISCORD_HOSTS.contains(host)) {
                return isDiscordInviteMissing(DISCORD_INVITE.matcher(path));
            }
        } catch (RestClientException exception) {
            log.warn("Не удалось проверить контакт мастера на {}: {}", host, exception.getClass().getSimpleName());
        }
        return false;
    }

    /**
     * Telegram отвечает 200 и на несуществующий ник, отличается сама страница:
     * нет имени, а в заголовке — заглушка вместо названия.
     */
    private boolean isTelegramMissing(String path) {
        Matcher name = TELEGRAM_NAME.matcher(path);
        if (name.matches()) {
            String username = name.group(1);
            return !TELEGRAM_RESERVED.contains(username.toLowerCase(Locale.ROOT))
                    && isTelegramStub("/" + username, "Telegram: Contact @" + username);
        }

        Matcher invite = TELEGRAM_INVITE.matcher(path);
        return invite.matches()
                && isTelegramStub("/joinchat/" + invite.group(1), "Join group chat on Telegram");
    }

    private boolean isTelegramStub(String path, String stubTitle) {
        Answer answer = get(telegramUrl + path);
        String page = answer.body().toLowerCase(Locale.ROOT);
        return answer.status() == 200
                && page.contains("property=\"og:title\" content=\"" + stubTitle.toLowerCase(Locale.ROOT) + "\"")
                && !page.contains("tgme_page_title");
    }

    private boolean isDiscordInviteMissing(Matcher invite) {
        if (!invite.matches()) {
            return false;
        }
        Answer answer = get(discordUrl + "/api/v10/invites/" + invite.group(1));
        return answer.status() == 404 && DISCORD_UNKNOWN_INVITE.matcher(answer.body()).find();
    }

    private Answer get(String url) {
        return restClient.get().uri(URI.create(url)).exchange((request, response) -> {
            String body = response.bodyTo(String.class);
            return new Answer(response.getStatusCode().value(), body == null ? "" : body);
        });
    }

    private static String withoutTrailingSlash(String url) {
        return url.strip().replaceFirst("/+$", "");
    }

    private record Answer(int status, String body) {
    }
}
