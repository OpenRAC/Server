package com.openrac.api.net.netty;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.LastHttpContent;

import com.openrac.api.model.LiveFeed;
import com.openrac.api.model.message.network.StaffActionResponse;
import com.openrac.api.net.http.AuditRecord;
import com.openrac.api.utils.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;

/**
 * The connections staff keep open to see changes as they happen, as server-sent events. A reader that
 * falls behind is dropped, never waited for.
 */

public final class EventStream {
    private static final String NOTHING = "{}";

    private final Map<Channel, String> subscribers = new ConcurrentHashMap<>(); // Each with its bearer.
    private final Set<Channel> chatReaders = ConcurrentHashMap.newKeySet();
    private final BiPredicate<String, Boolean> sessions;
    private volatile Runnable listener = () -> {};

    /**
     * @param sessions Whether a bearer may still read, and whether chat too.
     */

    public EventStream(BiPredicate<String, Boolean> sessions) {
        this.sessions = sessions;
    }

    /**
     * Adds a connection whose session the router just checked.
     * @param channel The connection.
     * @param authorization Its bearer, checked again on every heartbeat.
     * @param chat Whether it also receives live chat.
     */

    public void subscribe(Channel channel, String authorization, boolean chat) {
        subscribers.put(channel, authorization);
        if (chat) chatReaders.add(channel);

        channel.closeFuture().addListener(ignored -> {
            forget(channel);
            listener.run();
        });
        send(channel, "READY", NOTHING);
        listener.run();
    }

    /**
     * Ends every connection whose session is over, and tells the others the stream still works.
     */

    public void sendHeartbeats() {
        subscribers.forEach((channel, authorization) -> {
            if (sessions.test(authorization, chatReaders.contains(channel))) {
                send(channel, "HEARTBEAT", NOTHING);
                return;
            }

            forget(channel);
            send(channel, "EXPIRED", NOTHING);
            channel.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT).addListener(ChannelFutureListener.CLOSE);
        });
    }

    /**
     * @param change A committed change staff should see at once.
     */

    public void announce(AuditRecord change) {
        publish("ADMIN_ACTION", new StaffActionResponse(change.getAction(), change.getTarget()));
    }

    /**
     * @param event The event's name.
     * @param body What it carries, without private addresses.
     */

    public void publish(String event, Object body) {
        // Most of the time nobody is watching.
        if (subscribers.isEmpty()) return;

        String data = JsonUtils.toJson(body);
        subscribers.keySet().forEach(channel -> send(channel, event, data));
    }

    /**
     * Passes a message on without keeping it.
     * @param line A chat message.
     */

    public void publishChat(LiveFeed.Line line) {
        if (chatReaders.isEmpty()) return;

        String data = JsonUtils.toJson(line);
        chatReaders.forEach(channel -> send(channel, "CHAT", data));
    }

    /**
     * @return Whether anyone is watching.
     */

    public boolean isWatched() {
        return !subscribers.isEmpty();
    }

    /**
     * @return Whether anyone is reading live chat.
     */

    public boolean isChatWatched() {
        return !chatReaders.isEmpty();
    }

    /**
     * @param channel A connection that ended.
     */

    private void forget(Channel channel) {
        subscribers.remove(channel);
        chatReaders.remove(channel);
    }

    /**
     * @param channel A reader.
     * @param event The event's name.
     * @param data One line of JSON.
     */

    private static void send(Channel channel, String event, String data) {
        // Queueing for a stalled reader would fill the memory.
        if (!channel.isWritable()) {
            channel.close();
            return;
        }
        String frame = "event: " + event + "\ndata: " + data + "\n\n";
        channel.writeAndFlush(new DefaultHttpContent(Unpooled.copiedBuffer(frame, StandardCharsets.UTF_8)));
    }

    /**
     * @param listener Runs whenever a connection opens or ends.
     */

    public void setListener(Runnable listener) {
        this.listener = listener;
    }
}
