package club.ttg.findgame.invitation;

import java.util.UUID;

/**
 * Письмо с приглашением, которое нужно отправить после фиксации транзакции:
 * иначе адресат мог бы получить ссылку на приглашение, которого в базе нет.
 */
record GameInvitationMailRequested(String email, UUID gameId, String gameTitle, UUID token, UUID inviteCode) {
}
