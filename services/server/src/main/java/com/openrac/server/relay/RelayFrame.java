package com.openrac.server.relay;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.RelayKind;
import com.openrac.net.packets.RoomChannel;
import com.openrac.net.packets.out.RelayPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;

import java.util.Set;

/**
 * One relayed frame as the server sorts it: the packet every receiver gets, and what its first
 * bytes say about it. Up Your Arsenal's port starts each payload with a {@link RelayKind}; a room
 * packet then carries the game's class and channel bytes and the game's message. Only movement is
 * replaceable: channel 9's four pad samples per local player and channel 0's player commands, which
 * the game itself keeps one of per player. Everything else must arrive, in order.
 */

public final class RelayFrame {
    // Kinds the port only ever sends from the party's host.
    private static final Set<RelayKind> HOST_KINDS = Set.of(RelayKind.OBJECT_WIDE, RelayKind.MATCH_END_WIDE, RelayKind.ROOM_STATE);

    private static final int CHANNEL_OFFSET = 2; // After the kind and class bytes.
    private static final int MESSAGE_OFFSET = 3; // Where the game's message starts.
    private static final int STREAM_ORDINAL_OFFSET = MESSAGE_OFFSET + 0x17; // The high byte of the message's word at +0x14.

    private final Session sender;
    private final RelayKind kind; // Null when the payload names none.
    private final RoomChannel channel; // Null unless it is a room packet on a game channel.
    private final Delivery delivery;
    private final long key; // Sender, channel and player: what a newer frame replaces.
    private final int length; // Payload bytes.
    private final boolean oversized;
    private final RelayPacket packet;

    /**
     * Sorts a payload a member sent.
     * @param sender The member that sent it.
     * @param payload The bytes after the target.
     */

    public RelayFrame(Session sender, byte[] payload) {
        this.sender = sender;
        this.length = payload.length;
        this.packet = new RelayPacket(sender.getId(), payload);

        kind = payload.length > 0 ? RelayKind.get(Byte.toUnsignedInt(payload[0])) : null;

        // Only a room packet of the game's channels names a channel.
        boolean channelled = kind == RelayKind.ROOM_PACKET && payload.length > CHANNEL_OFFSET
                && Byte.toUnsignedInt(payload[1]) == NetworkConstants.ROOM_CHANNEL_CLASS;

        channel = channelled ? RoomChannel.get(Byte.toUnsignedInt(payload[CHANNEL_OFFSET])) : null;

        int player = getPlayer(channel, payload);

        // Without a kind nothing is known; only movement is replaceable.
        if (kind == null) delivery = Delivery.UNKNOWN;
        else delivery = player >= 0 ? Delivery.REPLACEABLE : Delivery.RELIABLE;

        key = (long) sender.getId() << 32 | (long) (channel == null ? 0xFF : channel.ordinal()) << 8 | Math.max(player, 0);

        // A room packet must fit the game's 0x600-byte inbox entries.
        if (kind == RelayKind.ROOM_PACKET) oversized = payload.length - 1 > NetworkConstants.MAX_ROOM_PACKET_LENGTH;
        else oversized = payload.length > Constants.MAX_RELAY_LENGTH;
    }

    /**
     * Finds which of a console's players a movement message is about.
     * @param channel The message's channel, or null.
     * @param payload The relay payload.
     * @return The player byte for replaceable movement, or -1 for anything else.
     */

    private static int getPlayer(RoomChannel channel, byte[] payload) {
        // Only movement is replaced by what follows it.
        if (channel == null) return -1;

        return switch (channel) {
            // Bit 25 of the word at +0x14 is the local player (func_L39_00677740).
            case PLAYER_STATE_STREAM -> payload.length > STREAM_ORDINAL_OFFSET ? (payload[STREAM_ORDINAL_OFFSET] >> 1) & 1 : 0;

            // The first byte is the player's slot (func_L39_0064EA40's send).
            case PLAYER_STATE_CHANGE -> payload.length > MESSAGE_OFFSET ? Byte.toUnsignedInt(payload[MESSAGE_OFFSET]) : 0;

            default -> -1;
        };
    }

    /**
     * Describes the frame for a log line.
     * @return The kind, the channel when it has one, and the size.
     */

    public String describe() {
        String what = kind == null ? "no kind" : kind.name();

        // Room packets are told apart by their channel.
        if (channel != null) what += " channel " + channel.ordinal() + " (" + channel.name() + ")";

        return what + ", " + length + " bytes";
    }

    /**
     * @return The member that sent the frame.
     */

    public Session getSender() {
        return sender;
    }

    /**
     * @return The payload's kind, or null when it names none.
     */

    public RelayKind getKind() {
        return kind;
    }

    /**
     * @return The room packet's channel, or null.
     */

    public RoomChannel getChannel() {
        return channel;
    }

    /**
     * @return What the frame may suffer on its way.
     */

    public Delivery getDelivery() {
        return delivery;
    }

    /**
     * @return Whether a newer frame with the same key makes this one stale.
     */

    public boolean isReplaceable() {
        return delivery == Delivery.REPLACEABLE;
    }

    /**
     * @return The sender, channel and player a newer frame replaces this one for.
     */

    public long getKey() {
        return key;
    }

    /**
     * @return The payload's length in bytes.
     */

    public int getLength() {
        return length;
    }

    /**
     * @return Whether the frame is larger than the receiving game takes.
     */

    public boolean isOversized() {
        return oversized;
    }

    /**
     * @return Whether only a party's host sends this kind.
     */

    public boolean isHostKind() {
        return kind != null && HOST_KINDS.contains(kind);
    }

    /**
     * @return The packet every receiver gets, stamped with the sender's id.
     */

    public RelayPacket getPacket() {
        return packet;
    }
}
