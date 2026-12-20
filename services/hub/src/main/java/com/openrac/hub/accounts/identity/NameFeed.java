package com.openrac.hub.accounts.identity;

import io.netty.channel.Channel;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.util.concurrent.GlobalEventExecutor;

import com.openrac.hub.accounts.AccountController;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.HubPacket;

/**
 * Incremental replication over the existing registered hub link.
 */

public final class NameFeed {
    private static final ChannelGroup subscribers = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);

    /**
     * @param channel Registered game server.
     * @param cursor Last verified sequence on that server.
     */

    public static void send(Channel channel, long cursor) {
        Directory directory = AccountController.directory();

        // A legacy hub has no verified entries to offer.
        if (directory == null || cursor < 0) return;

        NameLog log = directory.getLog();
        OutputBuffer page = new OutputBuffer();

        subscribers.add(channel);
        synchronized (log) {
            long last = log.size();

            page.writeLong(last);
            // Even the largest records fit thirty at a time.
            for (int i = 0; i < 30 && cursor < last; i++) page.writeString(log.entry(++cursor));
        }

        channel.writeAndFlush(new HubPacket(Opcodes.Hub.NAMES, page));
    }

    /**
     * Wake subscribed regions immediately on revocation or a new claim.
     */

    public static void changed() {
        subscribers.writeAndFlush(new HubPacket(Opcodes.Hub.NAMES_CHANGED));
    }
}
