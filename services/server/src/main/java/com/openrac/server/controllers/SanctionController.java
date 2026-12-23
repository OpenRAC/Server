package com.openrac.server.controllers;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.policy.PolicyRule;
import com.openrac.common.net.packets.model.policy.SanctionLimits;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.policy.ServerSettings;
import com.openrac.server.database.moderation.ModerationRule;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.packets.game.out.SanctionPacket;
import com.openrac.server.system.constants.ModerationConstants;

import java.net.SocketAddress;
import java.util.List;

/**
 * Enforces sanctions, this server's own and the hub's, and tells players about them. One projection
 * for a live action and the same restriction on a later login.
 */

public final class SanctionController {
    private SanctionController() {}

    /**
     * Sends a live decision to a connected player.
     * @param target Affected player.
     * @param action What was decided.
     * @param author Issuing name.
     * @param reason Reason shown to the player.
     * @param until Expiry in Unix milliseconds.
     * @param room Whether the decision ends with this game.
     */

    public static void sendNotice(Session target, Action action, String author, String reason, long until, boolean room) {
        // Older clients have no screen for it.
        if (target.hasAdminProtocol()) target.send(new SanctionPacket(action, author, reason, until, getAppeal(), room, false));
    }

    /**
     * Tells a player it was kicked, ahead of closing its connection.
     * @param target Affected player.
     * @param author Issuing name.
     * @param reason Reason shown to the player.
     */

    public static void sendKick(Session target, String author, String reason) {
        // Older clients only see the connection close.
        if (target.hasAdminProtocol()) target.send(new SanctionPacket(Action.KICK, author, reason, 0, getAppeal(), false, true));
    }

    /**
     * Checks address rules before HELLO and identity rules after authentication, turning a banned
     * player away.
     * @param channel Player connection.
     * @param modern Whether the client understands SANCTION.
     * @param account Verified account number.
     * @param key Verified player root.
     * @param device Signed install id.
     * @param name Current display name.
     * @param configured Whether a configured restriction already applies.
     * @return Whether the connection is closing.
     */

    public static boolean refuseBanned(Channel channel, boolean modern, long account, String key, String device, String name, boolean configured) {
        SocketAddress peer = channel.remoteAddress();

        for (ModerationRule rule : ServerModeration.local.getRules().findMatching(account, key, device, name, peer, 0)) {
            // Muted players may still log in.
            if (!rule.isBan()) continue;

            deny(channel, modern, rule);
            return true;
        }

        SanctionLimits limits = RegionController.getPolicy().limits(account, key, device, peer);

        // Neither the settings nor the hub ban this player.
        if (!configured && !limits.banned()) return false;

        // A ban from the settings has no end.
        long until = configured ? ModerationConstants.FOREVER : limits.ban();

        deny(channel, modern, findHubRule(Action.KEY, until, account, key, device, peer));

        return true;
    }

    /**
     * Combines local and hub deadlines and announces newly active restrictions.
     * @param session Affected player.
     * @param before Previous deadlines.
     * @param managed Current hub deadlines.
     * @return Enforced deadlines for this player.
     */

    public static SanctionLimits refresh(Session session, SanctionLimits before, SanctionLimits managed) {
        List<ModerationRule> rules = ServerModeration.local.getRules().findMatching(session.getAccountId(), session.getPlayerKey(),
                session.getInstallId(), session.getName(), session.getChannel().remoteAddress(), session.getId());

        long ban = managed.ban();
        long chat = managed.chat();
        long voice = managed.voice();

        for (ModerationRule rule : rules) {
            // The longest restriction of each kind holds.
            switch (rule.getAction()) {
                case CHAT -> chat = Math.max(chat, rule.until());
                case VOICE -> voice = Math.max(voice, rule.until());
                default -> ban = Math.max(ban, rule.until());
            }
        }

        // Older clients have no screen for any of them.
        if (session.hasAdminProtocol()) {
            announce(session, rules, Action.CHAT, chat, before.chat());
            announce(session, rules, Action.VOICE, voice, before.voice());
            announce(session, rules, Action.KEY, ban, before.ban());
        }

        return new SanctionLimits(ban, chat, voice);
    }

    /**
     * Closes a banned player's connection, saying why to a client that understands it.
     * @param channel Player connection.
     * @param modern Whether the client understands SANCTION.
     * @param rule The ban.
     */

    private static void deny(Channel channel, boolean modern, ModerationRule rule) {
        // An older client would take the packet for a broken frame.
        if (!modern) {
            channel.close();
            return;
        }

        SanctionPacket packet = new SanctionPacket(rule.getAction(), rule.author(), rule.reason(), rule.until(), rule.appeal(), false, true);

        channel.writeAndFlush(packet).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * Tells a player about a restriction whose deadline moved.
     * @param session Affected player.
     * @param rules The local rules it falls under.
     * @param action CHAT, VOICE, or KEY for any ban.
     * @param until The enforced deadline.
     * @param previous The deadline before.
     */

    private static void announce(Session session, List<ModerationRule> rules, Action action, long until, long previous) {
        // An unchanged or lifted restriction needs no screen.
        if (until == previous || until <= System.currentTimeMillis()) return;

        ModerationRule rule = rules.stream()
                .filter(each -> each.until() == until && (action == Action.KEY ? each.isBan() : each.getAction() == action))
                .findFirst()
                .orElseGet(() -> findHubRule(action, until, session.getAccountId(), session.getPlayerKey(), session.getInstallId(),
                        session.getChannel().remoteAddress()));

        session.send(new SanctionPacket(rule.getAction(), rule.author(), rule.reason(), until, rule.appeal(), false, rule.isBan()));
    }

    /**
     * Finds the hub's explanation of a deadline.
     * @param action CHAT, VOICE, or KEY for any ban.
     * @param until The deadline.
     * @param account Verified account number.
     * @param key Verified player root.
     * @param device Signed install id.
     * @param peer The other end of the connection.
     * @return The hub's rule, or a generic one when it gives no reason.
     */

    private static ModerationRule findHubRule(Action action, long until, long account, String key, String device, SocketAddress peer) {
        for (PolicyRule rule : RegionController.getPolicy().rules()) {
            // Only a rule with a public reason can explain it.
            if (rule.expires() != until || rule.reason() == null) continue;

            SanctionLimits limits = new ServerPolicy(ServerSettings.defaults, List.of(rule)).limits(account, key, device, peer);
            long deadline = switch (action) {
                case CHAT -> limits.chat();
                case VOICE -> limits.voice();
                default -> limits.ban();
            };

            // The rule may be about somebody else.
            if (deadline != until) continue;

            // The hub's own appeal page wins over the server's.
            String appeal = rule.appeal() == null || rule.appeal().isEmpty() ? getAppeal() : rule.appeal();

            return createRule(action, rule.author(), rule.reason(), until, appeal);
        }

        return createRule(action, "Server operator", "Server access restricted.", until, getAppeal());
    }

    /**
     * Describes a restriction that is no rule of this server.
     * @param action What it does.
     * @param author Who decided it.
     * @param reason The reason shown to the player.
     * @param until The deadline.
     * @param appeal Where to appeal.
     * @return The rule, without a number or a subject.
     */

    private static ModerationRule createRule(Action action, String author, String reason, long until, String appeal) {
        return new ModerationRule(0, action.ordinal(), "", "", "", author, reason, until, appeal);
    }

    /**
     * @return Where this server's players appeal.
     */

    private static String getAppeal() {
        return ServerModeration.local.getAppeal();
    }
}
