package club.ttg.findgame.invitation;

import club.ttg.findgame.account.AuthMailClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Отправляет письма с приглашениями, когда приглашения уже сохранены.
 *
 * Ссылка ведёт на страницу игры с токеном приглашения; у приватной игры к ней
 * добавляется код — иначе адресат её страницу не откроет.
 */
@Component
class GameInvitationMailListener {

    private final AuthMailClient mailClient;
    private final String siteUrl;

    GameInvitationMailListener(
            AuthMailClient mailClient,
            @Value("${discord-publications.site-url}") String siteUrl
    ) {
        this.mailClient = mailClient;
        this.siteUrl = siteUrl.endsWith("/") ? siteUrl.substring(0, siteUrl.length() - 1) : siteUrl;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onMailRequested(GameInvitationMailRequested mail) {
        mailClient.sendGameInvitation(mail.email(), mail.gameTitle(), invitationUrl(mail));
    }

    String invitationUrl(GameInvitationMailRequested mail) {
        UriComponentsBuilder url = UriComponentsBuilder.fromUriString(siteUrl)
                .path("/games/{gameId}")
                .queryParam("invitation", mail.token());

        if (mail.inviteCode() != null) {
            url.queryParam("inviteCode", mail.inviteCode());
        }

        return url.buildAndExpand(mail.gameId()).toUriString();
    }
}
