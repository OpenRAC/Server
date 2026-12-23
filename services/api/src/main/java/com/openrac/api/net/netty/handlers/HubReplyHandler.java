package com.openrac.api.net.netty.handlers;

import io.netty.channel.ChannelHandlerContext;

import com.openrac.api.net.hub.HubGreeting;
import com.openrac.api.system.constants.HubConstants;
import com.openrac.common.net.codec.AdminMessageReader;
import com.openrac.common.net.netty.handlers.PacketHandler;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Proves this service's identity to the hub once per connection, then hands over one answer at a time.
 */

public final class HubReplyHandler extends PacketHandler {
    private final ServerKey identity;
    private final AdminMessageReader reader = new AdminMessageReader();
    private final ArrayBlockingQueue<Object> replies = new ArrayBlockingQueue<>(1);
    private volatile Class<?> expected; // Null until the first request.
    private volatile HubGreeting greeting; // Null until the hub accepts the proof.
    private boolean proven;

    /**
     * @param identity The API's own signing key.
     */

    public HubReplyHandler(ServerKey identity) {
        this.identity = identity;
    }

    /**
     * Wakes a caller that would otherwise wait for an answer that cannot come.
     * @param context The lost connection.
     */

    @Override
    public void channelInactive(ChannelHandlerContext context) {
        replies.offer(Boolean.FALSE);
    }

    /**
     * @param context The connection.
     * @param packet The packet's type.
     * @param payload Its bytes.
     */

    @Override
    protected void route(ChannelHandlerContext context, Packets packet, InputBuffer payload) {
        // Only a hub with the pinned certificate may ask for a signature.
        if (packet != Packets.ADMIN || !identity.secure(context.channel())) {
            context.close();
            return;
        }

        AdminOpcode opcode = AdminOpcode.read(payload);
        if (opcode == AdminOpcode.CHALLENGE && !proven) prove(context, payload);
        else if (opcode == AdminOpcode.READY && proven && greeting == null) {
            greeting = HubGreeting.read(payload);
            replies.offer(greeting);
        } else if (opcode == AdminOpcode.RESPONSE && proven && expected != null) accept(payload);
        else context.close();
    }

    /**
     * @param context The connection.
     * @param payload The hub's challenge.
     */

    private void prove(ChannelHandlerContext context, InputBuffer payload) {
        String nonce = payload.readStrictString(HubConstants.KEY_LENGTH);
        // Sign nothing but a well-formed challenge.
        if (!PlayerKeys.isValid(nonce) || payload.size() > 0) {
            context.close();
            return;
        }

        proven = true;
        String proof = identity.sign((AdminConstants.DOMAIN + nonce).getBytes(StandardCharsets.UTF_8));
        context.writeAndFlush(new AdminPacket(AdminOpcode.PROOF, identity.publicKey(), proof));
    }

    /**
     * @param payload One part of an answer.
     */

    private void accept(InputBuffer payload) {
        Object reply = reader.read(payload, expected, AdminConstants.SNAPSHOT_BYTES);
        // Null until the last part arrived.
        if (reply != null) replies.offer(reply);
    }

    /**
     * Waits for the hub's next answer.
     * @param type What it must be.
     * @param <T> What it must be.
     * @return The answer, or null when it is late, wrong or never comes.
     * @throws InterruptedException When the service stops meanwhile.
     */

    public <T> T await(Class<T> type) throws InterruptedException {
        Object reply = replies.poll(HubConstants.REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return type.isInstance(reply) ? type.cast(reply) : null;
    }

    /**
     * @return What the hub said when it accepted this service.
     */

    public HubGreeting getGreeting() {
        return greeting;
    }

    /**
     * @param type What the next answer must read as.
     */

    public void setExpected(Class<?> type) {
        expected = type;
    }
}
