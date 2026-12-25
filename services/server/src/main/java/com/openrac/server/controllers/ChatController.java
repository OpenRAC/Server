package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.admin.NoticeKind;
import com.openrac.common.net.packets.model.admin.ServerNotice;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.net.packets.out.ChatPacket;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.values.ChatChannel;
import com.openrac.common.net.packets.values.ChatFormat;
import com.openrac.common.net.packets.values.ChatRefusal;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.chat.ChatMessage;
import com.openrac.server.game.chat.Social;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.moderation.SubjectKeys;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.system.constants.ChatConstants;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.List;

/**
 * Passes chat on to its sender's current audience. Nothing a client says decides who the sender
 * is, which team it is on or whether a line comes from the server, and only recipients who can
 * report keep a receipt. A line holds the membership lock, the monitor of {@link PartyController},
 * and in a party that party's own, so the audience is the one the sender saw.
 */

public class ChatController {
    /**
     * Sends a line to the public room, the party or the sender's team.
     * @param sender The session that wrote it.
     * @param channel The audience it chose.
     * @param message The line.
     */

    public static void send(Session sender, ChatChannel channel, ChatMessage message) {
        synchronized (PartyController.class) {
            Party party = sender.getParty();
            boolean lobby = channel == ChatChannel.LOBBY;

            // Lobby chat needs a public room, the other channels a party.
            if (lobby != (party == null)) {
                // Only legacy chat gets an error reply.
                if (message.id() == 0) sender.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
                else drop(sender, channel);

                return;
            }

            // Public rooms have no lock, so the membership lock guards them.
            synchronized (lobby ? PartyController.class : party) {
                send(sender, party, channel, message);
            }
        }
    }

    /**
     * Sends a line to an audience that cannot change meanwhile.
     * @param sender The session that wrote it.
     * @param party Its party, or null in a public room.
     * @param channel The audience it chose.
     * @param message The line.
     */

    private static void send(Session sender, Party party, ChatChannel channel, ChatMessage message) {
        List<Session> members = party == null ? LobbyController.getMembers(sender) : party.getMembers();
        boolean teamed = channel == ChatChannel.TEAM;
        int team = teamed ? party.getTeam(sender) : -1;

        // Absent, away or teamless senders reach nobody.
        if (!members.contains(sender) || sender.isAway() || teamed && team < 0) {
            drop(sender, channel);
            return;
        }

        // One moderation decision covers legacy, quick and extended chat, and the answer names it.
        ChatRefusal refusal = getRefusal(sender, message.format(), message.text());

        if (refusal != null) {
            sender.getRelay().getStats().reject(sender, "CHAT", "MUTED");
            refuse(sender, message, refusal);
            explain(sender);

            return;
        }

        sender.getMetrics().count(Counter.CHAT);

        OutgoingPacket packet = serialize(sender, channel, message);
        ReportEvidence evidence = EvidenceController.createRecord(packet.toByteArray(), System.currentTimeMillis());

        // Only a public room repeats its lines to those who come in.
        if (party == null) LobbyController.addLine(sender, message.format(), message.id(), message.body(), evidence);

        for (Session member : members) {
            // A block works both ways, and quietly.
            if (Social.isBlocked(sender, member)) continue;

            // An older client's roster may lack the sender in crowded rooms.
            if (party == null && isHiddenFrom(member, sender, members)) RosterController.sendExcerpt(members, member, sender);

            // Team chat only reaches the sender's team.
            if (teamed && party.getTeam(member) != team) continue;

            deliver(sender, member, channel, message, packet, evidence);
        }
    }

    /**
     * Hands a line to one recipient, with its receipt.
     * @param sender The session that wrote it.
     * @param member The recipient.
     * @param channel The audience it chose.
     * @param message The line.
     * @param packet The line as clients with cards read it.
     * @param evidence The receipt a reader can report it with.
     */

    private static void deliver(Session sender, Session member, ChatChannel channel, ChatMessage message, OutgoingPacket packet, ReportEvidence evidence) {
        // Card holders get the new packet.
        if (member.getCard() != null) {
            EvidenceController.deliver(member, sender.getId(), message.id(), evidence);
            member.send(packet);
        }
        // Older clients only get party text.
        else if (channel == ChatChannel.PARTY && message.format() == ChatFormat.TEXT) member.send(new ChatPacket(sender.getId(), message.text()));
    }

    /**
     * Sends a line to one player. Only the two ends receive it, and the echo names the peer.
     * @param sender The session that wrote it.
     * @param target The peer's session id.
     * @param message The line.
     */

    public static void whisper(Session sender, int target, ChatMessage message) {
        synchronized (PartyController.class) {
            Session peer = SessionController.get(target);

            // The sender never learns which of these it was.
            if (!canWhisper(sender, peer)) {
                OutgoingPacket gone = new OutgoingPacket(Packets.WHISPER.ordinal(), Opcodes.Whisper.GONE.ordinal());

                gone.writeInt(target);
                sender.send(gone);
                explain(sender);

                return;
            }

            sender.getMetrics().count(Counter.CHAT);

            OutgoingPacket line = new OutgoingPacket(Packets.WHISPER.ordinal(), Opcodes.Whisper.LINE.ordinal());

            line.append(sender.serialize());
            line.writeLong(sender.getAccountId());
            line.writeInt(target);
            line.writeInt(message.id());
            line.writeBytes(message.body());

            EvidenceController.deliver(peer, sender.getId(), message.id(), EvidenceController.createRecord(line.toByteArray(), System.currentTimeMillis()));
            peer.send(line);
            sender.send(line);
        }
    }

    /**
     * Tells a client with a card why nobody saw its line, so it can say so. Older clients skip
     * the unknown channel.
     * @param sender The session that wrote the line.
     * @param message The line.
     * @param reason Why it went nowhere.
     */

    private static void refuse(Session sender, ChatMessage message, ChatRefusal reason) {
        // A legacy line has no id, and a client without a card reads no CHAT2.
        if (message.id() == 0 || sender.getCard() == null) return;

        OutgoingPacket refusal = new OutgoingPacket(Packets.CHAT2.ordinal());

        refusal.writeInt(sender.getId());
        refusal.writeUnsignedByte(ChatConstants.REFUSED_CHANNEL);
        refusal.writeUnsignedByte(reason.ordinal());
        refusal.writeInt(message.id());
        sender.send(refusal);
    }

    /**
     * Tells a new player, once a session, why typed chat did not go out.
     * @param sender The session that wrote the line.
     */

    private static void explain(Session sender) {
        // A sanction announced itself when it began.
        if (sender.getAccess().isChatMuted() || !isQuickOnly(sender)) return;

        // A box after every line would be worse than silence.
        if (!sender.getSocial().takeChatHint()) return;

        int matches = ServerModeration.local.getTrust().getRecord(SubjectKeys.ofKey(sender.getPlayerKey())).matches();
        String progress = matches + " of " + ModerationConstants.QUICK_CHAT_MATCHES;

        NoticeController.send(sender, new ServerNotice(NoticeKind.INFO,
                "You cannot type in chat yet. Finished games on this server: " + progress + ". Quick messages work now.", ""));
    }

    /**
     * Logs a line that reached no audience.
     * @param sender The session that wrote it.
     * @param channel The audience it chose.
     */

    private static void drop(Session sender, ChatChannel channel) {
        sender.getRelay().getStats().reject(sender, "CHAT", "AUDIENCE");
        Log.debug("Chat drop session=" + sender.getId() + " channel=" + channel.ordinal() + " reason=audience");
    }

    /**
     * @param sender The session that wrote the line.
     * @param peer The player it names, or null.
     * @return Whether the line may reach that player.
     */

    private static boolean canWhisper(Session sender, Session peer) {
        // The peer must be somebody else, here and able to show it.
        if (peer == null || peer == sender || peer.isAway() || !peer.getClient().hasRooms() || !peer.getChannel().isActive()) return false;

        // Both have to be known by their cards.
        if (sender.isAway() || sender.getCard() == null || peer.getCard() == null) return false;

        return getRefusal(sender, ChatFormat.TEXT, null) == null && !Social.isBlocked(sender, peer) && AdmissionRules.isAdmitted(sender) && AdmissionRules.isAdmitted(peer);
    }

    /**
     * @param viewer A member of a public room.
     * @param sender The member that speaks.
     * @param members The room's members.
     * @return Whether an older client's roster leaves the speaker out.
     */

    private static boolean isHiddenFrom(Session viewer, Session sender, List<Session> members) {
        return members.size() > ChatConstants.LEGACY_ROSTER && !viewer.getClient().hasRooms() && members.indexOf(sender) >= ChatConstants.LEGACY_FIXED_ROWS;
    }

    /**
     * Reads the mute once, since it can end at any moment.
     * @param sender A session.
     * @param format How its line is written.
     * @param text The typed text, or null.
     * @return Why it may not say that, or null when it may: muted players say nothing, new keys only quick messages.
     */

    private static ChatRefusal getRefusal(Session sender, ChatFormat format, String text) {
        if (sender.getAccess().isChatMuted()) return ChatRefusal.MUTED;

        // Presets the client sends as text count as quick messages.
        boolean typed = format == ChatFormat.TEXT && (text == null || !ChatConstants.QUICK_TEXTS.contains(text));

        return typed && isQuickOnly(sender) ? ChatRefusal.QUICK_ONLY : null;
    }

    /**
     * @param sender A session.
     * @return Whether it still has to finish games before it may type.
     */

    private static boolean isQuickOnly(Session sender) {
        return ServerModeration.local.getTrust().isQuickOnly(sender.getPlayerKey());
    }

    /**
     * @param sender The session that wrote the line.
     * @param channel The audience it chose.
     * @param message The line.
     * @return The packet clients with cards read.
     */

    private static OutgoingPacket serialize(Session sender, ChatChannel channel, ChatMessage message) {
        OutgoingPacket packet = new OutgoingPacket(Packets.CHAT2.ordinal());

        packet.writeInt(sender.getId());
        packet.writeUnsignedByte(channel.ordinal());
        packet.writeUnsignedByte(message.format().ordinal());
        packet.writeInt(message.id());
        packet.writeBytes(message.body());

        return packet;
    }
}
