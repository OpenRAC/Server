package com.openrac.common.controllers;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.ModConstants;
import com.openrac.common.utils.logger.Log;

/**
 * Keeps modded clients out of online play. The hub and the game server check the same optional HELLO
 * suffix before creating any session.
 */

public final class ModStateController {

    private ModStateController() {}

    /**
     * @param channel Connection that sent HELLO.
     * @param payload Optional mod state after the room width.
     * @param features The flags from this HELLO.
     * @return Whether the service should proceed with admission.
     */

    public static boolean admit(Channel channel, InputBuffer payload, int features) {
        // Extended clients must send the declaration before their extension word.
        boolean optional = ModConstants.ALLOW_MISSING_STATE && (features & CapabilityConstants.CLIENT_EXTENDED) == 0;

        // Operators watch this line before they stop taking old clients.
        if (payload.size() == 0) Log.info("Missing mod state peer=" + channel.id().asShortText() + " allowed=" + optional + ".");

        // An unmodded client goes on to its session.
        if (accepts(payload, optional)) return true;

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

    /**
     * Rejects any declaration except the complete, case-sensitive string "none".
     * @param payload Bytes following the client's room width.
     * @param optional Whether an absent declaration is allowed.
     * @return Whether this client may proceed.
     */

    static boolean accepts(InputBuffer payload, boolean optional) {
        int length = ModConstants.NO_MODS.length();

        // Clients from before the declaration existed send nothing.
        if (payload.size() == 0) return optional;

        // A partial field must not reach the string reader.
        if (payload.size() < Short.BYTES + length || payload.buffer().getShort(payload.buffer().position()) != length) return false;

        return ModConstants.NO_MODS.equals(payload.readString());
    }
}
