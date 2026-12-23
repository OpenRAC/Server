package com.openrac.server.moderation;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.moderation.ModerationStore.Rule;

import java.net.SocketAddress;
import java.net.URI;
import java.util.List;

/** One projection for a live action and the same restriction on a later login. */

public final class Sanctions {
    private Sanctions() {}

    static String url(String text) {
        try {
            URI uri = URI.create(text);
            if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.toASCIIString().length() <= 256) return uri.toASCIIString();
        } catch (IllegalArgumentException ignored) {
            // A bad optional URL must never hide a sanction.
        }
        return "";
    }

    static String clipped(String text, int limit) {
        int at = 0, bytes = 0;
        while (at < text.length()) {
            int cp = text.codePointAt(at);
            bytes += cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
            if (bytes > limit) break;
            at += Character.charCount(cp);
        }
        return text.substring(0, at);
    }

    static OutgoingPacket packet(int kind, String author, String reason, long until, String appeal, boolean room, boolean closing) {
        OutgoingPacket out = new OutgoingPacket(Packets.SANCTION.ordinal(), kind);
        out.writeUnsignedByte((room ? 1 : 0) | (closing ? 2 : 0));
        out.writeInt(until == Long.MAX_VALUE ? -1 : (int)Math.clamp((until - System.currentTimeMillis() + 999) / 1000, 0, Integer.MAX_VALUE));
        out.writeString(clipped(author, 64));
        out.writeString(clipped(reason, 128));
        out.writeString(url(appeal));
        return out;
    }

    /**
     * Sends a live decision to a connected player.
     * @param target Affected player.
     * @param kind Game action ordinal.
     * @param author Issuing name.
     * @param reason Reason shown to the player.
     * @param until Expiry in Unix milliseconds.
     * @param room Whether the decision ends with this game.
     */

    public static void notice(Session target, int kind, String author, String reason, long until, boolean room) {
        if (target.adminProtocol()) target.send(packet(kind, author, reason, until, ModerationStore.local.appeal, room, false));
    }

    static void kicked(Session target, String author, String reason) {
        if (target.adminProtocol()) target.send(packet(ModerationStore.KICK, author, reason, 0, ModerationStore.local.appeal, false, true));
    }

    private static void deny(Channel channel, boolean modern, Rule rule) {
        if (modern) channel.writeAndFlush(packet(rule.kind(), rule.author(), rule.reason(), rule.until(), rule.appeal(), false, true))
                .addListener(ChannelFutureListener.CLOSE);
        else channel.close();
    }

    private static Rule managed(int kind, long until, long account, String key, String device, SocketAddress peer) {
        for (Admin.Rule rule : RegionAdmin.policy().rules()) {
            if (rule.expires() != until || rule.reason() == null) continue;
            Admin.Limits decision = new Admin.Policy(Admin.Settings.defaults, List.of(rule)).limits(account, key, device, peer);
            if ((kind == ModerationStore.CHAT ? decision.chat() : kind == ModerationStore.VOICE ? decision.voice() : decision.ban()) != until) continue;
            return new Rule(0, kind, "", "", "", rule.author(), rule.reason(), until,
                    rule.appeal() == null || rule.appeal().isEmpty() ? ModerationStore.local.appeal : rule.appeal());
        }
        return new Rule(0, kind, "", "", "", "Server operator", "Server access restricted.", until, ModerationStore.local.appeal);
    }

    /**
     * Checks address rules before HELLO and identity rules after authentication.
     * @param channel Player connection.
     * @param modern Whether the client understands SANCTION.
     * @param account Verified account number.
     * @param key Verified player root.
     * @param device Signed install id.
     * @param name Current display name.
     * @param configured Whether a configured restriction already applies.
     * @return Whether the connection is closing.
     */

    public static boolean refused(Channel channel, boolean modern, long account, String key, String device, String name, boolean configured) {
        for (Rule rule : ModerationStore.local.matching(account, key, device, name, channel.remoteAddress(), 0)) {
            if (rule.ban()) {
                deny(channel, modern, rule);
                return true;
            }
        }
        Admin.Limits managed = RegionAdmin.policy().limits(account, key, device, channel.remoteAddress());
        if (!configured && !managed.banned()) return false;
        deny(channel, modern, managed(ModerationStore.KEY, configured ? Long.MAX_VALUE : managed.ban(), account, key, device, channel.remoteAddress()));
        return true;
    }

    /**
     * Combines local and hub deadlines and announces newly active restrictions.
     * @param session Affected player.
     * @param before Previous deadlines.
     * @param managed Current hub deadlines.
     * @return Enforced deadlines for this player.
     */

    public static Admin.Limits refresh(Session session, Admin.Limits before, Admin.Limits managed) {
        long ban = managed.ban(), chat = managed.chat(), voice = managed.voice();
        List<Rule> rules = ModerationStore.local.matching(session.getAccountId(), session.getPlayerKey(), session.getInstallId(),
                session.getName(), session.getChannel().remoteAddress(), session.getId());
        for (Rule rule : rules) {
            if (rule.kind() == ModerationStore.CHAT) chat = Math.max(chat, rule.until());
            else if (rule.kind() == ModerationStore.VOICE) voice = Math.max(voice, rule.until());
            else ban = Math.max(ban, rule.until());
        }
        if (session.adminProtocol()) {
            changed(session, rules, ModerationStore.CHAT, chat, before.chat());
            changed(session, rules, ModerationStore.VOICE, voice, before.voice());
            changed(session, rules, ModerationStore.KEY, ban, before.ban());
        }
        return new Admin.Limits(ban, chat, voice);
    }

    private static void changed(Session session, List<Rule> rules, int kind, long until, long previous) {
        if (until == previous || until <= System.currentTimeMillis()) return;
        Rule rule = rules.stream().filter(r -> r.until() == until && (kind == ModerationStore.KEY ? r.ban() : r.kind() == kind))
                .findFirst().orElseGet(() -> managed(kind, until, session.getAccountId(), session.getPlayerKey(),
                        session.getInstallId(), session.getChannel().remoteAddress()));
        session.send(packet(rule.kind(), rule.author(), rule.reason(), until, rule.appeal(), false, rule.ban()));
    }
}
