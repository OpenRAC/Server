package com.openrac.net.packets.model;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

/**
 * The hub and the game server check the same optional HELLO suffix before creating any session.
 */

public final class AdmissionPolicy {
    private static final boolean ACCEPT_LEGACY = Environment.getBoolean("ALLOW_MISSING_MOD_STATE", true);

    private AdmissionPolicy() {
    }

    /**
     * Rejects any declaration except the complete, case-sensitive string "none".
     * @param payload Bytes following the client's room width.
     * @param legacy Whether an absent declaration is allowed.
     * @return Whether this client may proceed.
     */

    static boolean accepts(InputBuffer payload, boolean legacy) {
        if (payload.size() == 0) return legacy;
        if (payload.size() < 6 || payload.buffer().getShort(payload.buffer().position()) != 4) return false;
        return "none".equals(payload.readString());
    }

    /**
     * @param channel Connection that sent HELLO.
     * @param payload Optional mod state after the room width.
     * @return Whether the service should proceed with admission.
     */

    public static boolean admit(Channel channel, InputBuffer payload) {
        if (payload.size() == 0) Log.info("Missing mod state peer=" + channel.remoteAddress() + " allowed=" + ACCEPT_LEGACY);
        if (accepts(payload, ACCEPT_LEGACY)) return true;

        Log.warning("Admission refused peer=" + channel.remoteAddress() + " reason=MODS");
        channel.writeAndFlush(new ErrorPacket(Opcodes.Error.MODS, "Turn off mods to play online.")).addListener(ChannelFutureListener.CLOSE);
        return false;
    }
}
