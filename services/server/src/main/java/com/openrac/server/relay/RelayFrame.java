package com.openrac.server.relay;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.RelayKind;
import com.openrac.net.packets.RoomChannel;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.RelayPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;

import java.util.Arrays;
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

    private static final int STREAM_ORDINAL_OFFSET = 0x17; // From the message: the high byte of its word at +0x14.
    private static final int RELIABLE_SEND_FLAGS = 0x50; // Typed send flags that ask for every copy to arrive.

    private final Session sender;
    private final RelayKind kind; // Null when the payload names none.
    private final RoomChannel channel; // Null unless it is a room packet on a game channel.
    private final Delivery delivery;
    private final long key; // Sender, channel and player: what a newer frame replaces.
    private final int length; // Payload bytes.
    private final boolean oversized;
    private final OutgoingPacket packet;

    /**
     * Sorts a payload a member sent.
     * @param sender The member that sent it.
     * @param payload The bytes after the target.
     */

    public RelayFrame(Session sender, byte[] payload) {
        this(sender, payload, new RelayPacket(sender.getId(), payload));
    }

    /**
     * Sorts a payload with a packet already built for it. The fallback has the same movement key and queue budget as the original relay.
     * @param sender The member that sent it.
     * @param payload The bytes after the target.
     * @param packet The packet every receiver gets.
     */

    public RelayFrame(Session sender, byte[] payload, OutgoingPacket packet) {
        this.sender = sender;
        this.length = payload.length;
        this.packet = packet;

        // An empty payload names no kind.
        kind = payload.length > 0 ? RelayKind.get(Byte.toUnsignedInt(payload[0])) : null;

        // Typed flags sit between the kind and the class.
        boolean typed = kind == RelayKind.TYPED;
        boolean roomPacket = kind == RelayKind.ROOM_PACKET || typed;
        int classOffset = typed ? 2 : 1;
        int channelOffset = classOffset + 1;
        int messageOffset = channelOffset + 1;

        // Only a room packet of the game's channels names a channel.
        boolean channelled = roomPacket && payload.length > channelOffset
                && Byte.toUnsignedInt(payload[classOffset]) == NetworkConstants.ROOM_CHANNEL_CLASS;

        channel = channelled ? RoomChannel.get(Byte.toUnsignedInt(payload[channelOffset])) : null;

        // Flags asking for reliable delivery keep even movement from being replaced.
        boolean reliableFlags = typed && payload.length > 1 && (Byte.toUnsignedInt(payload[1]) & RELIABLE_SEND_FLAGS) != 0;
        int player = reliableFlags ? -1 : getPlayer(channel, payload, messageOffset);

        // Without a kind nothing is known about the frame.
        if (kind == null) delivery = Delivery.UNKNOWN;
        else delivery = player >= 0 ? Delivery.REPLACEABLE : Delivery.RELIABLE;

        // Frames outside a game channel share one channel slot.
        key = (long) sender.getId() << 32 | (long) (channel == null ? 0xFF : channel.ordinal()) << 8 | Math.max(player, 0);

        // A room packet must fit the game's 0x600-byte inbox entries.
        if (roomPacket) oversized = payload.length - (classOffset) > NetworkConstants.MAX_ROOM_PACKET_LENGTH;
        else oversized = payload.length > Constants.MAX_RELAY_LENGTH;
    }

    /**
     * Rebuilds the frame for a legacy receiver. The flags are stripped only on the wire, so the outbox still honors the game's reliable bit.
     * @param typed The typed payload, with its flags byte.
     * @return A frame whose packet carries the payload without the flags.
     */

    public RelayFrame legacy(byte[] typed) {
        byte[] plain = Arrays.copyOfRange(typed, 1, typed.length);
        plain[0] = (byte) RelayKind.ROOM_PACKET.ordinal();
        return new RelayFrame(sender, typed, new RelayPacket(sender.getId(), plain));
    }

    /**
     * Finds which of a console's players a movement message is about.
     * @param channel The message's channel, or null.
     * @param payload The relay payload.
     * @param messageOffset Where the game's message starts in the payload.
     * @return The player byte for replaceable movement, or -1 for anything else.
     */

    private static int getPlayer(RoomChannel channel, byte[] payload, int messageOffset) {
        // Only movement is replaced by what follows it.
        if (channel == null) return -1;

        return switch (channel) {
            // Bit 25 of the word at +0x14 is the local player (func_L39_00677740).
            case PLAYER_STATE_STREAM -> payload.length > messageOffset + STREAM_ORDINAL_OFFSET ? (payload[messageOffset + STREAM_ORDINAL_OFFSET] >> 1) & 1 : 0;

            // The first byte is the player's slot (func_L39_0064EA40's send).
            case PLAYER_STATE_CHANGE -> payload.length > messageOffset ? Byte.toUnsignedInt(payload[messageOffset]) : 0;

            default -> -1;
        };
    }

    /**
     * Describes the frame for a log line.
     * @return The kind, the channel when it has one, and the size.
     */

    public String describe() {
        // A payload can name no kind.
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

    public OutgoingPacket getPacket() {
        return packet;
    }
}
