package com.openrac.server.game.campaign;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.system.constants.CampaignConstants;
import com.openrac.common.system.constants.NetworkConstants;

/**
 * The channels of a room that plays Deadlocked's campaign, and the size of their messages.
 */

public enum CampaignChannel {
    INPUT(CampaignConstants.INPUT_CHANNEL, CampaignConstants.MIN_INPUT_BYTES, CampaignConstants.MAX_INPUT_BYTES),
    CONTROL(CampaignConstants.CONTROL_CHANNEL, CampaignConstants.MIN_CONTROL_BYTES, CampaignConstants.MAX_CONTROL_BYTES),
    STATE(CampaignConstants.STATE_CHANNEL, CampaignConstants.MIN_STATE_BYTES, CampaignConstants.MAX_STATE_BYTES);

    private final int id;
    private final int least;
    private final int most;

    /**
     * @param id The channel byte of its room packets.
     * @param least The bytes of its shortest message.
     * @param most The bytes of its longest.
     */

    CampaignChannel(int id, int least, int most) {
        this.id = id;
        this.least = least;
        this.most = most;
    }

    /**
     * Finds the channel of a relayed payload.
     * @param payload The payload, kind byte first.
     * @return The channel, or null when it is no room packet of one.
     */

    public static CampaignChannel find(byte[] payload) {
        // Every message has something behind the channel's byte.
        if (payload.length <= CampaignConstants.HEADER_BYTES || payload[0] != RelayKind.ROOM_PACKET.ordinal()
                || payload[1] != NetworkConstants.ROOM_CHANNEL_CLASS) return null;

        for (CampaignChannel channel : values()) if (channel.id == payload[2]) return channel;

        return null;
    }

    /**
     * @param message A message without its header.
     * @return The relayed payload that carries it.
     */

    public byte[] wrap(byte[] message) {
        byte[] payload = new byte[CampaignConstants.HEADER_BYTES + message.length];

        payload[0] = (byte) RelayKind.ROOM_PACKET.ordinal();
        payload[1] = NetworkConstants.ROOM_CHANNEL_CLASS;
        payload[2] = (byte) id;
        System.arraycopy(message, 0, payload, CampaignConstants.HEADER_BYTES, message.length);

        return payload;
    }

    /**
     * @param length The bytes of a relayed payload, its header included.
     * @return Whether a message of the channel can be that long.
     */

    public boolean isSized(int length) {
        return length >= CampaignConstants.HEADER_BYTES + least && length <= CampaignConstants.HEADER_BYTES + most;
    }

    /**
     * @param single Whether a send names one member.
     * @return Whether the channel goes to so many: input to everybody, a piece of memory to one.
     */

    boolean takes(boolean single) {
        return this == CONTROL || single == (this == STATE);
    }
}
