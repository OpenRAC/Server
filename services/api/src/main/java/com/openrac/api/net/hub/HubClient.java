package com.openrac.api.net.hub;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.ssl.SslContext;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.netty.HubChannelInitializer;
import com.openrac.api.net.netty.handlers.HubReplyHandler;
import com.openrac.api.system.constants.HubConstants;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.admin.AdminReply;
import com.openrac.common.net.packets.model.menus.UiMenuRequest;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.model.players.NameRemoval;
import com.openrac.common.net.packets.model.players.PlayerDirectory;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.social.SocialReply;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.utils.auth.ServerKey;

import java.util.concurrent.TimeUnit;

/**
 * The link to the hub: one request at a time, so a late answer can never pass for the next one. A
 * broken link is replaced by the next request.
 */

public final class HubClient implements HubLink {
    // The address of the caller a request is answered for.
    public static final ScopedValue<String> source = ScopedValue.newInstance();

    private static final String UNSUPPORTED = "UNSUPPORTED";

    private final EventLoopGroup group;
    private final ServerKey identity;
    private final SslContext tls;
    private final String host;
    private final int port;
    private Channel channel; // Null while disconnected.
    private HubReplyHandler replies;

    /**
     * @param group The event loops that carry the connection.
     * @param identity The API's own signing key, which the hub knows.
     * @param tls Checks the hub's certificate.
     * @param address The hub's host and port.
     */

    public HubClient(EventLoopGroup group, ServerKey identity, SslContext tls, String address) {
        this.group = group;
        this.identity = identity;
        this.tls = tls;

        int colon = address.lastIndexOf(':');
        // An IPv6 address stands in brackets.
        host = address.substring(0, colon).replace("[", "").replace("]", "");
        port = Integer.parseInt(address.substring(colon + 1));
    }

    /**
     * @param after The last event this service stored.
     * @return The network right now, with the events since.
     */

    @Override
    public synchronized NetworkSnapshot snapshot(long after) {
        connect();
        AdminPacket request = new AdminPacket(AdminOpcode.SNAPSHOT);
        request.writeLong(after);
        return exchange(request, NetworkSnapshot.class);
    }

    /**
     * @param command An authorized command, or a new policy.
     * @return The code the hub or the server answered with.
     */

    @Override
    public synchronized String execute(AdminCommand command) {
        connect();
        return exchange(AdminOpcode.COMMAND, command, AdminReply.class).result();
    }

    /**
     * @param request A question about clans, recoveries or mirrors, or one change.
     * @return The hub's answer.
     */

    @Override
    public synchronized SocialReply social(SocialRequest request) {
        connect();
        return exchange(AdminOpcode.SOCIAL, request, SocialReply.class);
    }

    /**
     * @param request One server.
     * @return The menus it adds to its players' game.
     */

    @Override
    public synchronized UiMenus menus(UiMenuRequest request) {
        connect();
        return exchange(AdminOpcode.MENUS, request, UiMenus.class);
    }

    /**
     * @param request What a signed-in player asked for on the website.
     * @return The hub's answer.
     */

    @Override
    public synchronized WebReply web(WebRequest request) {
        connect();
        return exchange(AdminOpcode.WEB, withSource(request, replies.getGreeting().features()), WebReply.class);
    }

    /**
     * @return The hub's key for comparing networks. It changes when the hub restarts.
     */

    @Override
    public synchronized String networkKey() {
        connect();
        String key = replies.getGreeting().networkKey();
        // An earlier hub has none, and staff can do without.
        if (key.isEmpty()) throw ApiException.unavailable();

        return key;
    }

    /**
     * @param request The name to take from an account, and why.
     * @return The code the hub answered with, or UNSUPPORTED from an earlier hub.
     */

    public synchronized String removeName(NameRemoval request) {
        connect();
        if (!replies.getGreeting().supports(AdminConstants.READY_REMOVE_NAME)) return UNSUPPORTED;

        return exchange(AdminOpcode.REMOVE_NAME, request, AdminReply.class).result();
    }

    /**
     * @return The public accounts of a hub without a database.
     */

    public synchronized PlayerDirectory directory() {
        connect();
        return exchange(new AdminPacket(AdminOpcode.DIRECTORY), PlayerDirectory.class);
    }

    /**
     * Ends the connection. The next request opens another.
     */

    @Override
    public synchronized void close() {
        if (channel != null) channel.close();
        channel = null;
    }

    /**
     * Adds the caller's address to social changes, where the hub limits each network.
     * @param request A player's request.
     * @param features What the hub can do.
     * @return The same request, with the address when the hub expects one.
     */

    static WebRequest withSource(WebRequest request, int features) {
        if ((features & AdminConstants.READY_SOCIAL_ADDRESS) == 0) return request;

        return switch (request.operation()) {
            case INVITE, ACCEPT, REMOVE, UNBLOCK, LEAVE ->
                    new WebRequest(request.operation(), request.account(), request.peer(), source.orElse(""), request.proof());
            default -> request;
        };
    }

    /**
     * Opens and authenticates a connection, unless one is still up.
     */

    private void connect() {
        if (channel != null && channel.isActive()) return;

        replies = new HubReplyHandler(identity);
        ChannelInitializer<Channel> initializer = new HubChannelInitializer(tls, host, port, replies);
        ChannelFuture connected = new Bootstrap().group(group).channel(NioSocketChannel.class)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, HubConstants.CONNECT_TIMEOUT_MILLIS).handler(initializer).connect(host, port);
        channel = connected.channel();
        // Requests wait here, so give up well before their own deadline.
        if (!connected.awaitUninterruptibly(HubConstants.CONNECT_WAIT_SECONDS, TimeUnit.SECONDS) || !connected.isSuccess()) {
            close();
            throw ApiException.unavailable();
        }

        channel.writeAndFlush(new AdminPacket(AdminOpcode.BEGIN));
        receive(HubGreeting.class);
    }

    /**
     * @param opcode What the request is.
     * @param body Its record.
     * @param type What the answer reads as.
     * @param <T> What the answer reads as.
     * @return The answer.
     */

    private <T> T exchange(AdminOpcode opcode, Object body, Class<T> type) {
        replies.setExpected(type);
        AdminPacket.send(channel, opcode, body);
        return receive(type);
    }

    /**
     * @param request A request without a record.
     * @param type What the answer reads as.
     * @param <T> What the answer reads as.
     * @return The answer.
     */

    private <T> T exchange(AdminPacket request, Class<T> type) {
        replies.setExpected(type);
        channel.writeAndFlush(request);
        return receive(type);
    }

    /**
     * @param type What the answer reads as.
     * @param <T> What the answer reads as.
     * @return The answer. Without one the connection is given up.
     */

    private <T> T receive(Class<T> type) {
        try {
            T reply = replies.await(type);
            if (reply != null) return reply;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        close();
        throw ApiException.unavailable();
    }
}
