package com.openrac.server.game.relay;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.system.constants.StreamConstants;
import com.openrac.server.game.campaign.CampaignChannel;
import com.openrac.server.game.rac4.ArenaChannels;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RelayConstants;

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
    /* Events that also travel beside the movement, as a lost TCP segment would hold them back. The
       receiving game takes the first of the two. */
    private static final Set<RoomChannel> copiedChannels = Set.of(RoomChannel.PLAYER_STATE_CHANGE, RoomChannel.DAMAGE_EVENT,
            RoomChannel.VEHICLE_UPDATE, RoomChannel.HIT_CLAIM, RoomChannel.WEAPON_FIRE, RoomChannel.KNOCKBACK);

    /* What is of no use later: movement and what goes with a moment of it. The next one replaces
       it, or a late one would only surprise the player. The game picks the same frames. A request
       to replay the objects is no such moment, as the game makes some of them only once. */
    private static final Set<RoomChannel> momentaryChannels = Set.of(RoomChannel.PLAYER_STATE_CHANGE, RoomChannel.VEHICLE_UPDATE,
            RoomChannel.PLAYER_STATE_STREAM, RoomChannel.HIT_CLAIM, RoomChannel.WEAPON_FIRE, RoomChannel.KNOCKBACK, RoomChannel.TALKING_FLAG);

    // Kinds the port only ever sends from the party's host.
    private static final Set<RelayKind> hostKinds = Set.of(RelayKind.OBJECT_WIDE, RelayKind.MATCH_END_WIDE, RelayKind.ROOM_STATE, RelayKind.WORLD);

    private final Session sender;
    private final RelayKind kind; // Null when the payload names none.
    private final RoomChannel channel; // Null for everything but channels both games have.
    private final CampaignChannel campaign; // Null unless it is a message of Deadlocked's campaign.
    private final String channelName; // As its game calls it, or null.
    private final boolean momentary; // Whether it is of no use after a while.
    private final Delivery delivery;
    private final long key; // Sender, channel and player: what a newer frame replaces.
    private final int length; // Payload bytes.
    private final boolean oversized;
    private final boolean part;
    private final boolean odd;
    private final boolean full;
    private final int number; // The movement packet's own, or -1.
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

        int id = channelled ? Byte.toUnsignedInt(payload[channelOffset]) : -1;

        // Deadlocked numbers what comes after a match's channels differently.
        boolean arena = sender.getClient().getGame() == OnlineGame.DEADLOCKED;

        channel = !arena || ArenaChannels.isShared(id) ? RoomChannel.get(id) : null;

        campaign = arena ? CampaignChannel.find(payload) : null;

        // The others go by Deadlocked's own names.
        if (campaign != null) channelName = campaign.name();
        else if (arena) channelName = ArenaChannels.getName(id);
        else channelName = channel == null ? null : channel.name();

        momentary = arena && ArenaChannels.isTalking(id) || campaign == CampaignChannel.INPUT || campaign == CampaignChannel.STATE
                || channel != null && momentaryChannels.contains(channel);

        // Flags asking for reliable delivery keep even movement from being replaced.
        boolean reliableFlags = typed && payload.length > 1 && (Byte.toUnsignedInt(payload[1]) & RelayConstants.RELIABLE_SEND_FLAGS) != 0;
        int player = reliableFlags ? -1 : getPlayer(channel, payload, messageOffset);

        // Each input repeats those before it, so a newer one replaces it.
        if (campaign == CampaignChannel.INPUT) player = 0;

        int ordinal = messageOffset + StreamConstants.ORDINAL_OFFSET;

        boolean stream = channel == RoomChannel.PLAYER_STATE_STREAM && payload.length > ordinal;
        int flags = stream ? payload[ordinal] : 0;

        part = stream && (flags & StreamConstants.VIEW_MASK) == StreamConstants.PART;
        odd = part && (flags & StreamConstants.ODD_MASK) != 0;
        full = (flags & StreamConstants.FULL) != 0;
        number = stream ? Byte.toUnsignedInt(payload[messageOffset + StreamConstants.NUMBER_OFFSET]) : -1;

        // Without a kind nothing is known about the frame.
        if (kind == null) delivery = Delivery.UNKNOWN;
        else delivery = player >= 0 ? Delivery.REPLACEABLE : Delivery.RELIABLE;

        // Frames outside a game channel share one channel slot.
        key = (long) sender.getId() << 32 | (long) (channel == null ? 0xFF : channel.ordinal()) << 8 | Math.max(player, 0);

        // A campaign's channels have limits of their own.
        if (campaign != null) oversized = !campaign.isSized(payload.length);
        // A room packet must fit the game's 0x600-byte inbox entries.
        else if (roomPacket) oversized = payload.length - classOffset > NetworkConstants.MAX_ROOM_PACKET_LENGTH;
        else oversized = payload.length > RelayConstants.MAX_RELAY_LENGTH;
    }

    /**
     * Rebuilds the frame for a legacy receiver. The flags are stripped only on the wire, so the outbox still honors the game's reliable bit.
     * @param typed The typed payload, with its flags byte.
     * @return A frame whose packet carries the payload without the flags.
     */

    public RelayFrame createLegacy(byte[] typed) {
        byte[] plain = Arrays.copyOfRange(typed, 1, typed.length);
        plain[0] = (byte) RelayKind.ROOM_PACKET.ordinal();
        return new RelayFrame(sender, typed, new RelayPacket(sender.getId(), plain));
    }

    /**
     * Describes the frame for a log line.
     * @return The kind, the channel when it has one, and the size.
     */

    public String describe() {
        // A payload can name no kind.
        String what = kind == null ? "no kind" : kind.name();

        // Room packets are told apart by their channel.
        if (channelName != null) what += " channel " + channelName;

        return what + ", " + length + " bytes";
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
            case PLAYER_STATE_STREAM -> payload.length > messageOffset + StreamConstants.ORDINAL_OFFSET
                    ? (payload[messageOffset + StreamConstants.ORDINAL_OFFSET] >> 1) & 1 : 0;

            // The first byte is the player's slot (func_L39_0064EA40's send).
            case PLAYER_STATE_CHANGE -> payload.length > messageOffset ? Byte.toUnsignedInt(payload[messageOffset]) : 0;

            default -> -1;
        };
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
     * @return The campaign's channel it is a message of, or null.
     */

    public CampaignChannel getCampaign() {
        return campaign;
    }

    /**
     * @return The room packet's channel as its game calls it, or null.
     */

    public String getChannelName() {
        return channelName;
    }

    /**
     * @return Whether it still matters after a while.
     */

    boolean isLasting() {
        return !momentary && !isStamped() && !isReplaceable();
    }

    /**
     * @return Whether this is a player's movement, which a newer one replaces.
     */

    public boolean isMovement() {
        return channel == RoomChannel.PLAYER_STATE_STREAM && isReplaceable();
    }

    /**
     * @return Whether this has only the first ticks of a movement packet, which comes whole later.
     */

    public boolean isPart() {
        return part;
    }

    /**
     * @return Whether this part only saves a tick of waiting. One with a state is needed.
     */

    public boolean isSpare() {
        return odd && !full;
    }

    /**
     * @return Whether this movement ends with the player's place, which no other sample repeats.
     */

    public boolean hasPlace() {
        return full;
    }

    /**
     * @param newer A later frame of the same sender.
     * @return Whether that one has all this one has: more ticks of the same movement packet.
     */

    boolean isReplacedBy(RelayFrame newer) {
        return part && !full && newer.number == number && newer.key == key;
    }

    /**
     * @return Whether it goes out as a RELAY_STATE packet, whose stamp tells what was lost.
     */

    boolean isStamped() {
        return !(packet instanceof RelayPacket);
    }

    /**
     * @return Whether this event may also travel beside the movement.
     */

    public boolean isCopied() {
        return channel != null && copiedChannels.contains(channel);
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
        return kind != null && hostKinds.contains(kind);
    }

    /**
     * @return The packet every receiver gets, stamped with the sender's id.
     */

    public OutgoingPacket getPacket() {
        return packet;
    }
}
