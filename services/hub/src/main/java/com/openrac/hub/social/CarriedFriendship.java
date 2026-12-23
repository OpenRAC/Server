package com.openrac.hub.social;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.directory.Certificates;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Friendship;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.DirectoryConstants;
import com.openrac.hub.system.constants.SocialConstants;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * A friendship made at another hub, with the proof of both decisions, that a player brings along.
 */

final class CarriedFriendship {

    /**
     * Adds the friendship to the owner's address book. The peer grants access separately.
     * @param command The signed command, with the proof in Base64.
     * @param own The owner's home.
     * @param now Epoch second.
     */

    static void restore(SocialCommand command, HomeState own, long now) {
        Refusal.QUOTA.unless(command.value().length() <= SocialConstants.MAX_PROOF_LENGTH);
        String[] fields = new String(Base64.getDecoder().decode(command.value()), StandardCharsets.US_ASCII).split("\n", -1);

        Refusal.INVALID.unless(fields.length == SocialConstants.CARRIED_FIELDS && PlayerKeys.isValid(fields[0]) && fields[1].matches("[0-9]{1,12}"));
        String hub = fields[0];
        long since = Long.parseLong(fields[1]);
        SocialCommand sent = readDecision(fields[2], fields[4], hub, SocialAction.INVITE);
        SocialCommand accepted = readDecision(fields[3], fields[5], hub, SocialAction.ACCEPT);

        requirePair(command.root(), sent, accepted);
        long expires = Long.parseLong(sent.value().split(",", -1)[1]);

        Refusal.EXPIRED.unless(since > 0 && since <= now && since < expires && expires - since <= SocialConstants.INVITATION_SECONDS);
        String peer = sent.root().equals(command.root()) ? accepted.root() : sent.root();

        Refusal.QUOTA.unless(own.getFriends().size() < SocialConstants.MAX_FRIENDS && !own.getBlocks().contains(peer) && !own.getFriends().containsKey(peer));
        own.getFriends().put(peer, new Friendship(since, fields[2], fields[3], fields[4], fields[5]));
        own.getCarried().put(peer, hub);
    }

    /**
     * Refuses two decisions that do not belong together, or to somebody else.
     * @param root The owner.
     * @param sent The invitation.
     * @param accepted The acceptance.
     */

    private static void requirePair(String root, SocialCommand sent, SocialCommand accepted) {
        String[] target = sent.value().split(",", -1);

        Refusal.OWNER.unless(target.length == 2 && target[0].equals(accepted.root()) && target[1].matches("[0-9]{1,12}")
                && !sent.root().equals(accepted.root()) && accepted.value().equals(PlayerKeys.hash(sent.signed()))
                && (root.equals(sent.root()) || root.equals(accepted.root())));
    }

    /**
     * @param signed A signed decision.
     * @param certificate The chain behind its device.
     * @param hub The hub it was made at.
     * @param action What it must be.
     * @return The verified decision.
     */

    private static SocialCommand readDecision(String signed, String certificate, String hub, SocialAction action) {
        Refusal.QUOTA.unless(signed.length() <= SocialConstants.MAX_COMMAND_LENGTH && certificate.length() <= DirectoryConstants.MAX_CERTIFICATE_LENGTH);
        SocialCommand command = SocialCommand.read(signed);

        Refusal.OWNER.unless(command.action() == action && command.version() > 0 && Certificates.isDelegated(certificate, hub, command.root(), command.author()));

        return command;
    }
}
