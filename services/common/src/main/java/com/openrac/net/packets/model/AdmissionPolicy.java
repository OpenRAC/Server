package com.openrac.net.packets.model;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

/**
 * The hub and the game server check the same optional HELLO suffix before creating any session.
 */

public final class AdmissionPolicy {
    private static final boolean ACCEPT_LEGACY = Environment.getBoolean("ALLOW_MISSING_MOD_STATE", true);

    /**
     * Static checks only, so nothing creates an instance.
     */

    private AdmissionPolicy() {
    }

    /**
     * Rejects any declaration except the complete, case-sensitive string "none".
     * @param payload Bytes following the client's room width.
     * @param legacy Whether an absent declaration is allowed.
     * @return Whether this client may proceed.
     */

    static boolean accepts(InputBuffer payload, boolean legacy) {
        // Clients from before the declaration existed send nothing.
        if (payload.size() == 0) return legacy;

        // "none" plus its two byte length is exactly six bytes.
        if (payload.size() < 6 || payload.buffer().getShort(payload.buffer().position()) != 4) return false;
        return "none".equals(payload.readString());
    }

    /**
     * @param channel Connection that sent HELLO.
     * @param payload Optional mod state after the room width.
     * @param features The flags from this HELLO.
     * @return Whether the service should proceed with admission.
     */

    public static boolean admit(Channel channel, InputBuffer payload, int features) {
        // Extended clients must send the declaration before their extension word.
        boolean legacy = ACCEPT_LEGACY && (features & NetworkConstants.CLIENT_EXTENDED) == 0;
        if (payload.size() == 0) Log.info("Missing mod state peer=" + channel.id().asShortText() + " allowed=" + legacy + ".");
        if (accepts(payload, legacy)) return true;

        refuseMods(channel);
        return false;
    }

    /**
     * The greeting and later card updates use the same player-facing error.
     * @param channel Connection that declared a mod.
     */

    public static void refuseMods(Channel channel) {
        Log.warning("Admission refused peer=" + channel.id().asShortText() + " reason=MODS.");
        channel.writeAndFlush(new ErrorPacket(Opcodes.Error.MODS, "Turn off mods to play online.")).addListener(ChannelFutureListener.CLOSE);
    }
}
