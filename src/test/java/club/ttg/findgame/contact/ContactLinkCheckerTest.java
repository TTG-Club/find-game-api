package club.ttg.findgame.contact;

import club.ttg.findgame.config.ContactCheckProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ContactLinkCheckerTest {

    private static final String TELEGRAM = "http://telegram.test";
    private static final String DISCORD = "http://discord.test";
    private static final String UNKNOWN_INVITE = "{\"message\": \"Unknown Invite\", \"code\": 10006}";

    private final ContactCheckProperties properties = new ContactCheckProperties();
    private RestClient restClient;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        properties.setTelegramUrl(TELEGRAM + "/");
        properties.setDiscordUrl(DISCORD);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://t.me/Nobody_Here", "https://t.me/Nobody_Here/", "http://www.t.me/Nobody_Here?start=1",
            "https://telegram.me/Nobody_Here"
    })
    void unknownTelegramNameIsMissing(String link) {
        server.expect(requestTo(TELEGRAM + "/Nobody_Here"))
                .andRespond(withSuccess(page("Telegram: Contact @nobody_here", false), MediaType.TEXT_HTML));

        assertThat(checker().isMissing(link)).isTrue();
        server.verify();
    }

    @Test
    void existingTelegramNameIsNotMissing() {
        server.expect(requestTo(TELEGRAM + "/master"))
                .andRespond(withSuccess(page("Мастер", true), MediaType.TEXT_HTML));

        assertThat(checker().isMissing("https://t.me/master")).isFalse();
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://t.me/+AbCdEf_12345", "https://t.me/joinchat/AbCdEf_12345"})
    void deadTelegramInviteIsMissing(String link) {
        server.expect(requestTo(TELEGRAM + "/joinchat/AbCdEf_12345"))
                .andRespond(withSuccess(page("Join group chat on Telegram", false), MediaType.TEXT_HTML));

        assertThat(checker().isMissing(link)).isTrue();
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://discord.gg/strahd", "https://discord.com/invite/strahd", "https://discordapp.com/invite/strahd/"
    })
    void unknownDiscordInviteIsMissing(String link) {
        server.expect(requestTo(DISCORD + "/api/v10/invites/strahd"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .body(UNKNOWN_INVITE).contentType(MediaType.APPLICATION_JSON));

        assertThat(checker().isMissing(link)).isTrue();
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"200, {\"code\":\"strahd\"}", "404, no route", "429, {\"code\":0}", "403, blocked", "502, bad gateway"})
    void anyOtherDiscordAnswerIsNotMissing(int status, String body) {
        server.expect(requestTo(DISCORD + "/api/v10/invites/strahd"))
                .andRespond(withStatus(HttpStatus.valueOf(status)).body(body).contentType(MediaType.TEXT_PLAIN));

        assertThat(checker().isMissing("https://discord.gg/strahd")).isFalse();
        server.verify();
    }

    @Test
    void unavailableMessengerDoesNotBlockGame() {
        server.expect(requestTo(TELEGRAM + "/master"))
                .andRespond(withException(new SocketTimeoutException("timeout")));

        assertThat(checker().isMissing("https://t.me/master")).isFalse();
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://vk.com/id1", "https://t.me/+79991234567", "https://t.me/share", "https://t.me/ab",
            "https://t.me/channel/15", "https://discord.com/users/123456789012345678", "https://t.me.evil.test/master",
            "http://localhost:8080/master", "mailto:master@example.org", "https://клуб.рф/мастер", "не ссылка"
    })
    void unsupportedLinkIsNotRequested(String link) {
        // Запросов сервер не ждёт: любой из них уронил бы тест.
        assertThat(checker().isMissing(link)).isFalse();
        server.verify();
    }

    @Test
    void disabledCheckSendsNothing() {
        properties.setEnabled(false);

        assertThat(checker().isMissing("https://t.me/master")).isFalse();
        server.verify();
    }

    private ContactLinkChecker checker() {
        return new ContactLinkChecker(restClient, properties);
    }

    /** Значимая часть страницы t.me: имя есть только у существующего контакта. */
    private static String page(String title, boolean exists) {
        return "<meta property=\"og:title\" content=\"" + title + "\">"
                + (exists ? "<div class=\"tgme_page_title\">" + title + "</div>" : "");
    }
}
