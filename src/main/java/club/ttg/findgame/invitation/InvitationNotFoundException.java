package club.ttg.findgame.invitation;

public class InvitationNotFoundException extends RuntimeException {

    public InvitationNotFoundException() {
        super("Приглашение не найдено");
    }
}
