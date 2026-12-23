package com.openrac.server;

import com.openrac.server.moderation.Sanctions;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.stats.StatsController;
import com.openrac.identity.Login;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.server.net.SecureDatagram;
import com.openrac.server.results.ResultOutbox;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.util.Arrays;

/**
 * Resolves public profiles against the local directory, even while the hub is down.
 */

public final class PlayerLogin {
    /**
     * Admits a player whose signed login proves a directory identity.
     * @param session Player answering the challenge.
     * @param answer The signed login.
     */

    public static void prove(Session session, String answer) {
        Login.Proof proof = Login.consume(session.getChannel(), answer);

        // A key cannot be swapped underneath party members.
        if (proof == null || session.getParty() != null || session.getAccountId() != 0) {
            Login.refuse(session.getChannel());
            return;
        }

        try {
            Profile profile = NameReplica.current().authorize(proof);

            // A fresh signature from a cancelled device is still refused.
            if (profile == null) {
                Login.refuse(session.getChannel());
                return;
            }

            String label = profile.name().isEmpty() ? profile.display() : profile.name() + " #" + profile.tag();
            if (Sanctions.refused(session.getChannel(), session.adminProtocol(), profile.id(), proof.root(), proof.install(), label,
                    blocked("BANNED_KEYS", proof.root()) || blocked("BANNED_DEVICES", proof.install()))) return;

            // Only explicit signed consent can close an existing session.
            if (!SessionRegistry.claim(session, profile, proof)) {
                Log.warning("Login refused session=" + session.getId() + " reason=ALREADY_PLAYING");
                session.send(new ErrorPacket(Opcodes.Error.ALREADY_PLAYING));
                return;
            }

            com.openrac.server.moderation.ModerationStore.local.registered(profile.root(), profile.created());
            Log.info("Login accepted session=" + session.getId() + " account=" + profile.id() + " method=proof");
            session.send(new AccountPacket(profile.id(), profile.display(), "", false));
            enableDatagrams(session);
            ResultOutbox service = ResultOutbox.current();
            if (profile.id() > 0 && (session.extensions() & Opcodes.EXT_RESULTS) != 0 && service != null) {
                StatsController.verified(session.getChannel(), service.store());
                service.connect(profile.id(), session.getChannel());
            }
        } catch (IllegalArgumentException invalid) {
            Login.refuse(session.getChannel());
        }
    }

    /**
     * Admits an unranked guest identified only by its device.
     * @param session Unranked session.
     * @param name Desired guest label.
     * @param install Device id scoped to this server.
     */

    public static void guest(Session session, String name, String install) {
        // A guest cannot acquire a ranking or bypass a device ban.
        if (!Login.guest(session.getChannel()) || session.getParty() != null || !session.getPlayerKey().isEmpty() || session.getAccountId() != 0
                || !PlayerKeys.valid(install)) {
            session.close();
            return;
        }

        String label = NameReplica.current().guest(name, install);
        if (Sanctions.refused(session.getChannel(), session.adminProtocol(), 0, "", install, label, blocked("BANNED_DEVICES", install))) return;
        session.identify(label, "", install, 0);
        Log.info("Login accepted session=" + session.getId() + " account=0 method=guest");
        session.send(new AccountPacket(0, session.getName(), "", false));
        enableDatagrams(session);
    }

    /**
     * Applies the operator's voice mutes, then offers the session its datagram key.
     * @param session The session that just logged in.
     */

    private static void enableDatagrams(Session session) {
        // Operators can silence a key or a device before voice starts.
        if ((!session.getPlayerKey().isEmpty() && blocked("VOICE_MUTED_KEYS", session.getPlayerKey()))
                || blocked("VOICE_MUTED_DEVICES", session.getInstallId())) {
            session.setVoiceMuted(true);
            Sanctions.notice(session, 2, "Server operator", "Voice disabled by server rules.", Long.MAX_VALUE, false);
        }
        SecureDatagram.offer(session);
    }

    /**
     * Checks one of the operator's comma separated lists.
     * @param setting The operator's ban list.
     * @param value Public identifier to check.
     * @return Whether this login is denied.
     */

    private static boolean blocked(String setting, String value) {
        return Arrays.asList(Environment.getString(setting, "").split(",")).contains(value);
    }
}
