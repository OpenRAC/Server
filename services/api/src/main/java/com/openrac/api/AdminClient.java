package com.openrac.api;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslHandler;

import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.netty.PacketChannelInitializer;
import com.openrac.net.netty.handlers.PacketHandler;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.AdminPacket;
import com.openrac.net.tls.ServerTls;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Serial exchanges prevent a timed-out reply from satisfying a later request. */

final class AdminClient implements HubLink {
    private final EventLoopGroup group;
    private final ServerKey identity;
    private final String host;
    private final int port;
    private final SslContext tls;
    private Channel channel;
    private Handler handler;

    AdminClient(EventLoopGroup group, ServerKey identity, SslContext tls, String address) {
        this.group = group;
        this.identity = identity;
        this.tls = tls;
        int colon = address.lastIndexOf(':');
        host = address.substring(0, colon).replace("[", "").replace("]", "");
        port = Integer.parseInt(address.substring(colon + 1));
    }

    /**
     * @param after Event cursor.
     * @return Live hub state.
     */

    @Override
    public synchronized Admin.Snapshot snapshot(long after) {
        connect();
        handler.expected = Admin.Snapshot.class;
        AdminPacket request = new AdminPacket(Admin.Op.SNAPSHOT);
        request.writeLong(after);
        channel.writeAndFlush(request);
        return receive(Admin.Snapshot.class);
    }

    /**
     * @param command Authorized operation.
     * @return Hub or game-server acknowledgement.
     */

    @Override
    public synchronized String execute(Admin.Command command) {
        connect();
        handler.expected = Admin.Reply.class;
        AdminPacket.send(channel, Admin.Op.COMMAND, command);
        return receive(Admin.Reply.class).result();
    }

    /**
     * @param request Public social query or revision-bound write.
     * @return Primary hub response.
     */

    @Override
    public synchronized Admin.SocialReply social(Admin.SocialRequest request) {
        connect();
        handler.expected = Admin.SocialReply.class;
        AdminPacket.send(channel, Admin.Op.SOCIAL, request);
        return receive(Admin.SocialReply.class);
    }

    /**
     * @param request Exact server registration.
     * @return Client-facing menus.
     */

    @Override
    public synchronized Admin.Menus menus(Admin.MenuRequest request) {
        connect();
        handler.expected = Admin.Menus.class;
        AdminPacket.send(channel, Admin.Op.MENUS, request);
        return receive(Admin.Menus.class);
    }

    /** @return The current hub's private, short-lived network key. */

    @Override
    public synchronized String networkKey() {
        connect();
        // An older hub can still serve the panel.
        if (handler.ready.networkKey.isEmpty()) throw Problem.unavailable();

        return handler.ready.networkKey;
    }

    /** Send only to a hub advertising the signed removal operation. */
    synchronized String removeName(Admin.RemoveName request) {
        connect();
        if ((handler.ready.features & Admin.READY_REMOVE_NAME) == 0) return "UNSUPPORTED";
        handler.expected = Admin.Reply.class;
        AdminPacket.send(channel, Admin.Op.REMOVE_NAME, request);
        return receive(Admin.Reply.class).result();
    }

    static final ScopedValue<String> source = ScopedValue.newInstance();

    /** @param request Authenticated player operation. @return Directory result. */

    @Override
    public synchronized Admin.WebReply web(Admin.WebRequest request) {
        connect();
        handler.expected = Admin.WebReply.class;
        AdminPacket.send(channel, Admin.Op.WEB, withSource(request, handler.ready.features));
        return receive(Admin.WebReply.class);
    }

    /** Only negotiated social writes carry the API's trusted transport address. */
    static Admin.WebRequest withSource(Admin.WebRequest request, int features) {
        if ((features & Admin.READY_SOCIAL_ADDRESS) == 0) return request;
        return switch (request.operation()) {
            case INVITE, ACCEPT, REMOVE, UNBLOCK, LEAVE ->
                    new Admin.WebRequest(request.operation(), request.account(), request.peer(), source.orElse(""), request.proof());
            default -> request;
        };
    }

    /** A broken link is replaced on the next poll, never mid-command. */

    @Override
    public synchronized void close() {
        if (channel != null) channel.close();
        channel = null;
    }

    /** @return Public records on a memory-only hub. */

    synchronized Admin.Directory directory() {
        connect();
        handler.expected = Admin.Directory.class;
        channel.writeAndFlush(new AdminPacket(Admin.Op.DIRECTORY));
        return receive(Admin.Directory.class);
    }

    /** Authenticate a new TLS channel when the previous connection ended. */

    private void connect() {
        if (channel != null && channel.isActive()) return;

        Handler peer = new Handler();
        handler = peer;
        ChannelFuture future = new Bootstrap().group(group).channel(NioSocketChannel.class).option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 3000)
                .handler(new ChannelInitializer<Channel>() {
                    /** @param link Fresh connection to the configured hub. */

                    @Override
                    protected void initChannel(Channel link) {
                        SslHandler secure = tls.newHandler(link.alloc(), host, port);
                        secure.setHandshakeTimeout(ServerTls.HANDSHAKE_SECONDS, TimeUnit.SECONDS);
                        link.pipeline().addLast(secure, new PacketChannelInitializer() {
                            /** @param pipeline Packet codecs following TLS. */

                            @Override
                            protected void addLastHandlers(ChannelPipeline pipeline) {
                                pipeline.addLast(peer);
                            }
                        });
                    }
                }).connect(host, port);
        channel = future.channel();
        if (!future.awaitUninterruptibly(4, TimeUnit.SECONDS) || !future.isSuccess()) {
            close();
            throw Problem.unavailable();
        }

        channel.writeAndFlush(new AdminPacket(Admin.Op.BEGIN));
        receive(Admin.Op.class);
    }

    /**
     * @param type Expected response class.
     * @param <T> Response type.
     * @return The sole matching response before the deadline.
     */

    private <T> T receive(Class<T> type) {
        try {
            Object result = handler.responses.poll(5, TimeUnit.SECONDS);
            if (type.isInstance(result)) return type.cast(result);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        close();
        throw Problem.unavailable();
    }

    /** Earlier hubs sent nothing, just the flags or just the network key. */

    static final class Ready {
        final String networkKey;
        final int features;

        Ready(InputBuffer payload) {
            // A lone byte is always the capability mask.
            if (payload.size() > 1) {
                networkKey = payload.readStrictString(64);
                if (!PlayerKeys.valid(networkKey) || payload.size() > 1) throw new BufferUnderflowException();
            } else networkKey = "";

            features = payload.size() == 1 ? payload.readUnsignedByte() : 0;
        }
    }

    /** Each reconnect gets its own queue and one signing opportunity. */

    private final class Handler extends PacketHandler {
        private final AdminPacket.Reader reader = new AdminPacket.Reader();
        private final ArrayBlockingQueue<Object> responses = new ArrayBlockingQueue<>(1);
        private volatile Class<?> expected;
        private boolean signed;
        private Ready ready;

        /** @param context Lost channel. */

        @Override
        public void channelInactive(ChannelHandlerContext context) {
            responses.offer(Boolean.FALSE);
        }

        /**
         * @param context Authenticated transport.
         * @param packet Decoded packet type.
         * @param payload Unconsumed frame bytes.
         */

        @Override
        protected void route(ChannelHandlerContext context, Packets packet, InputBuffer payload) {
            if (packet != Packets.ADMIN || !identity.secure(context.channel())) {
                context.close();
                return;
            }
            Admin.Op op = AdminPacket.opcode(payload);
            if (op == Admin.Op.CHALLENGE && !signed) {
                String nonce = payload.readStrictString(64);
                if (!PlayerKeys.valid(nonce) || payload.size() > 0) {
                    context.close();
                    return;
                }
                signed = true;
                String proof = identity.sign((Admin.DOMAIN + nonce).getBytes(StandardCharsets.UTF_8));
                context.writeAndFlush(new AdminPacket(Admin.Op.PROOF, identity.publicKey(), proof));
            } else if (signed && ready == null && op == Admin.Op.READY) {
                ready = new Ready(payload);
                responses.offer(op);
            } else if (signed && expected != null && op == Admin.Op.RESPONSE) {
                Object response = reader.read(payload, expected, Admin.SNAPSHOT_BYTES);
                if (response != null) responses.offer(response);
            } else context.close();
        }
    }
}
