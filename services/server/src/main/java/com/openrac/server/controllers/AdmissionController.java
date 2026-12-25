package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.Passwords;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.system.constants.AdmissionConstants;

import java.util.HashMap;
import java.util.Map;

/**
 * Answers players who ask to come in: how often they may ask, the server's password and every
 * refusal. The recent attempts are guarded by this class's own monitor, as they are checked before
 * and under the membership lock; unlocking a session holds the membership lock, the monitor of
 * {@link PartyController}.
 */

public class AdmissionController {
    private static final Map<String, Long> attempts = new HashMap<>(); // When each player may ask again.

    /**
     * Counts an attempt to get into a party. A fast loop of cancellations must not pin the last
     * place in a game.
     * @param session The player asking.
     * @param now The time, as Clock.now().
     * @return Whether it may make this attempt now.
     */

    public static synchronized boolean begin(Session session, long now) {
        attempts.values().removeIf(until -> until <= now);

        // A full table refuses everybody rather than forget anybody.
        return attempts.size() < AdmissionConstants.MAX_ATTEMPTS
                && attempts.putIfAbsent(session.getSubject(), now + AdmissionConstants.ATTEMPT_INTERVAL_MILLIS) == null;
    }

    /**
     * Refuses a request with nothing but its reason.
     * @param session The client asking.
     * @param reason The public refusal code.
     */

    public static void refuse(Session session, Opcodes.Error reason) {
        refuse(session, new ErrorPacket(reason));
    }

    /**
     * Refuses a request, logging and reporting only the public code.
     * @param session The client asking.
     * @param error The refusal, whose detail goes to the client alone.
     */

    public static void refuse(Session session, ErrorPacket error) {
        Log.info("Admission drop session=" + session.getId() + " reason=" + error.getReason() + ".");
        TelemetryController.logEvent(EventKind.REFUSAL, session, null, error.getReason().name(), 0);
        session.send(error);
    }

    /**
     * Checks the server's own password, which a session gives once before anything else.
     * @param session The session asking.
     * @param secret The password it gave.
     */

    public static void unlock(Session session, String secret) {
        // A password is never taken over an open link.
        if (!AdmissionRules.isSecure(session)) {
            answerUnlock(session, Opcodes.Error.SECURE_ONLY);
            return;
        }

        // It comes after the login and before the first party.
        if (!session.canChat() || session.getParty() != null) {
            answerUnlock(session, Opcodes.Error.NOT_LOGGED_IN);
            return;
        }

        // An open server takes any answer.
        if (!ServerListing.getPolicy().locked()) {
            answerUnlock(session, null);
            return;
        }

        Passwords.compute(session, () -> checkServerPassword(session, secret), error -> answerUnlock(session, error));
    }

    /**
     * Checks a guess at the server's password on a worker thread.
     * @param session The session guessing.
     * @param secret Its guess.
     * @return The error to send, or null for a right guess.
     */

    private static Opcodes.Error checkServerPassword(Session session, String secret) {
        // A server locked without a password lets nobody in.
        if (ServerPassword.verifier == null) return Opcodes.Error.PARTY_NOT_FOUND;

        return ServerPassword.verifier.check(session, secret);
    }

    /**
     * Lets a session in, or tells it why not.
     * @param session The session that asked.
     * @param reason Why it stays out, or null when its password was right.
     */

    private static void answerUnlock(Session session, Opcodes.Error reason) {
        synchronized (PartyController.class) {
            Opcodes.Error refusal = reason == null ? enter(session) : reason;
            PartyPacket reply = new PartyPacket(Opcodes.Party.CHANNEL2);

            // Zero means let in, anything else is the error's number plus one.
            reply.writeUnsignedByte(refusal == null ? 0 : refusal.ordinal() + 1);
            session.send(reply);

            // A locked server showed the player no maps until now.
            if (refusal == null && !session.getClient().hasMaps()) MapController.welcome(session);

            Log.info("Channel session=" + session.getId() + " result=" + (refusal == null ? "OK" : refusal));
        }
    }

    /**
     * Unlocks the server for a session, unless its other rules keep the player out.
     * @param session The session.
     * @return Why it stays out, or null.
     */

    private static Opcodes.Error enter(Session session) {
        session.getAccess().setUnlocked(true);

        // The right password opens nothing for a banned or unlisted player.
        if (!AdmissionRules.isAdmitted(session)) {
            session.getAccess().setUnlocked(false);
            return Opcodes.Error.PARTY_NOT_FOUND;
        }

        LobbyController.enter(session);

        return null;
    }

    /**
     * Digests the server's password at the first guess, as that takes a while.
     */

    private static final class ServerPassword {
        private static final Passwords verifier = AdmissionConstants.SERVER_PASSWORD.isEmpty() ? null : new Passwords(AdmissionConstants.SERVER_PASSWORD);
    }
}
