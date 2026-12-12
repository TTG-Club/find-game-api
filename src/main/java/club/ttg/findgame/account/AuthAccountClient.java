package club.ttg.findgame.account;

import club.ttg.findgame.config.AuthServiceProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Collection;
import java.util.UUID;

/**
 * Состояние учётной записи спрашивается у auth-service тем же токеном, с
 * которым пришёл пользователь: в самом токене признака подтверждённой почты
 * нет, а держать его копию у себя значило бы отвечать по устаревшим данным.
 */
@Slf4j
@Component
public class AuthAccountClient {

    private static final String SERVICE_TOKEN_HEADER = "X-Service-Token";

    private final RestClient restClient;
    private final String serviceToken;

    public AuthAccountClient(RestClient authServiceRestClient, AuthServiceProperties properties) {
        this.restClient = authServiceRestClient;
        this.serviceToken = properties.getServiceToken();
    }

    /**
     * Подтверждена ли почта у владельца токена.
     *
     * @param accessToken Токен запроса — им же авторизуется обращение к auth-service.
     * @throws AccountStatusUnavailableException auth-service не ответил: без
     * ответа состояние учётной записи неизвестно, и решать за него нельзя.
     */
    public boolean isEmailVerified(String accessToken) {
        if (!StringUtils.hasText(accessToken)) {
            throw new AccountStatusUnavailableException();
        }

        try {
            AuthAccount account = restClient.get()
                    .uri("/api/auth/me")
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                    .retrieve()
                    .body(AuthAccount.class);

            if (account == null) {
                throw new AccountStatusUnavailableException();
            }

            return account.emailVerified();
        } catch (RestClientException exception) {
            log.warn("Не удалось получить состояние учётной записи из auth-service", exception);
            throw new AccountStatusUnavailableException();
        }
    }

    /**
     * Принадлежит ли кому-то из пользователей один из адресов. Сами адреса
     * пользователей auth-service не раскрывает — отвечает только «да/нет».
     *
     * @param userIds Пользователи сайта.
     * @param emails Адреса почты.
     * @throws AccountStatusUnavailableException auth-service не ответил: без
     * ответа совпадение неизвестно, и считать, что его нет, нельзя.
     */
    public boolean anyEmailMatches(Collection<UUID> userIds, Collection<String> emails) {
        if (userIds.isEmpty() || emails.isEmpty()) {
            return false;
        }
        if (!StringUtils.hasText(serviceToken)) {
            log.warn("Секрет auth-service не задан: владельца почты не проверить");
            throw new AccountStatusUnavailableException();
        }

        try {
            EmailMatch match = restClient.post()
                    .uri("/api/internal/accounts/email-match")
                    .headers(headers -> headers.set(SERVICE_TOKEN_HEADER, serviceToken))
                    .body(new EmailMatchQuery(userIds, emails))
                    .retrieve()
                    .body(EmailMatch.class);

            if (match == null) {
                throw new AccountStatusUnavailableException();
            }

            return match.matches();
        } catch (RestClientException exception) {
            log.warn("Не удалось сверить почту пользователей в auth-service", exception);
            throw new AccountStatusUnavailableException();
        }
    }

    /** Тело запроса к auth-service. */
    record EmailMatchQuery(Collection<UUID> userIds, Collection<String> emails) {
    }

    /** Ответ auth-service на сверку почты. */
    record EmailMatch(boolean matches) {
    }

    /** Учётная запись глазами auth-service; остальные её поля здесь не нужны. */
    record AuthAccount(boolean emailVerified) {
    }
}
