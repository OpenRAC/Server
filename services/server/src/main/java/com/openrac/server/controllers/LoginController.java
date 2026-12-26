package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.directory.Profile;
import com.openrac.server.game.match.ResultOutbox;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.session.NameReplica;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.AdmissionConstants;

/**
 * Logs players in against the local directory, even while the hub is down. It keeps no state; two
 * logins of one player are ordered by {@link SessionController#claim}.
 */

public final class LoginController {
    /**
     * Logs in a player whose signed answer proves a directory identity.
     * @param session The session answering the challenge.
     * @param answer The signed login.
     */

    public static void prove(Session session, String answer) {
        LoginProof.Proof proof = LoginProof.consume(session.getChannel(), answer);

        // A key cannot be swapped underneath party members.
        if (proof == null || session.getParty() != null || session.getAccountId() != 0) {
            LoginProof.refuse(session.getChannel());
            return;
        }

        try {
            Profile profile = NameReplica.getLog().authorize(proof);

            // A fresh signature from a cancelled device is still refused.
            if (profile == null) LoginProof.refuse(session.getChannel());
            else logIn(session, profile, proof);
        } catch (IllegalArgumentException invalid) {
            LoginProof.refuse(session.getChannel());
        }
    }

    /**
     * Logs in a player the directory knows, unless it is banned or playing elsewhere.
     * @param session The session.
     * @param profile The player's public profile.
     * @param proof The verified login.
     */

    private static void logIn(Session session, Profile profile, LoginProof.Proof proof) {
        boolean banned = AdmissionConstants.BANNED_KEYS.contains(proof.root()) || AdmissionConstants.BANNED_DEVICES.contains(proof.install());

        // A refused player was told why.
        if (SanctionController.refuseBanned(session.getChannel(), session.hasAdminProtocol(), profile.id(), proof.root(), proof.install(),
                SessionController.getLabel(profile), banned)) return;

        // Only explicit signed consent can close an existing session.
        if (!SessionController.claim(session, profile, proof)) {
            Log.warning("Login refused session=" + session.getId() + " reason=ALREADY_PLAYING");
            session.send(new ErrorPacket(Opcodes.Error.ALREADY_PLAYING));
            return;
        }

        ServerModeration.local.getTrust().register(profile.root(), profile.created());
        Log.info("Login accepted session=" + session.getId() + " account=" + profile.id() + " method=proof");
        session.send(new AccountPacket(profile.id(), profile.getDisplayName(), "", false));
        enableDatagrams(session);
        connectResults(session, profile);
        MapController.welcome(session);
        BotController.offer(session);
    }

    /**
     * Lets a ranked player sign and read results, on a server that keeps them.
     * @param session The session.
     * @param profile The player's public profile.
     */

    private static void connectResults(Session session, Profile profile) {
        ResultOutbox outbox = ResultOutbox.getCurrent();

        // Only an account can hold a ranking, and only newer clients sign.
        if (outbox == null || profile.id() <= 0 || !session.getClient().hasExtension(CapabilityConstants.EXT_RESULTS)) return;

        StatsController.offerRanking(session.getChannel(), outbox.getStore());
        outbox.connect(profile.id(), session.getClient().getGame(), session.getChannel());
    }

    /**
     * Logs in a guest known only by its device, which can neither be ranked nor get around a ban
     * of that device.
     * @param session The session.
     * @param name The name it would like.
     * @param install Device id scoped to this server.
     */

    public static void guest(Session session, String name, String install) {
        // Guests log in once, before any party, with a proper device id.
        if (!LoginProof.guest(session.getChannel()) || session.getParty() != null || !session.getPlayerKey().isEmpty() || session.getAccountId() != 0
                || !PlayerKeys.isValid(install)) {
            session.close();
            return;
        }

        String label = NameReplica.getLog().createGuestName(name, install);

        // A refused player was told why.
        if (SanctionController.refuseBanned(session.getChannel(), session.hasAdminProtocol(), 0, "", install, label, AdmissionConstants.BANNED_DEVICES.contains(install))) return;

        session.identify(label, "", install, 0);
        Log.info("Login accepted session=" + session.getId() + " account=0 method=guest");
        session.send(new AccountPacket(0, session.getName(), "", false));
        enableDatagrams(session);
        MapController.welcome(session);
        BotController.offer(session);
    }

    /**
     * Applies the operator's voice mutes, then offers the session its datagram keys.
     * @param session The session that just logged in.
     */

    private static void enableDatagrams(Session session) {
        // Operators can silence a key or a device before voice starts.
        if (AdmissionConstants.VOICE_MUTED_KEYS.contains(session.getPlayerKey()) || AdmissionConstants.VOICE_MUTED_DEVICES.contains(session.getInstallId())) {
            session.getAccess().setVoiceMuted(true);
            SanctionController.sendNotice(session, Action.VOICE, "Server operator", "Voice disabled by server rules.", Long.MAX_VALUE, false);
        }

        SecureLink.offer(session);
    }
}
