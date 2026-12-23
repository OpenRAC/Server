package com.openrac.server.admin;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;

import com.openrac.api.ChatText;
import com.openrac.api.LiveFeed;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.party.Party;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/** Observes framed game traffic without changing buffers, membership or telemetry counters. */

public final class LocalFeed implements LiveFeed {
    private static final List<String> platforms = List.of("Windows", "Linux", "macOS", "Android");
    private static final List<String> inputs = List.of("Xbox", "PlayStation", "Switch", "Controller", "Keyboard + mouse", "Touch");

    private final Map<Channel, Tap> taps = new HashMap<>();
    private final Map<Integer, Long> voice = new HashMap<>();
    private final LongAdder incoming = new LongAdder();
    private final LongAdder outgoing = new LongAdder();
    private volatile Consumer<Line> chat;
    private DatagramFeed.Traffic socket;
    private long received;
    private long sent;

    /** Only join the exact local session. Registration ids can overlap across hubs. */

    @Override
    public Card card(Admin.Member member, Admin.Server server) {
        if (server.port() != Constants.PORT || !server.region().equals(Constants.REGION.name()) || !server.name().equals(Constants.SERVER_NAME)) return null;

        Session session = SessionRegistry.get(member.session());
        if (session == null || session.metrics.since != member.since() || session.getAccountId() != member.account()) return null;

        PlayerCard card = session.card();
        if (card == null) return null;
        if (!card.visible()) return new Card("Hidden", "Hidden");

        return new Card(card.platform() == 4 ? card.label() : platforms.get(card.platform()), inputs.get(card.input()));
    }

    /** Detect accepted speech from the existing counter, without inspecting voice packets. */

    @Override
    public synchronized Sample sample(Consumer<Line> chat) {
        this.chat = chat;
        Set<Channel> active = new HashSet<>();
        Set<Integer> present = new HashSet<>();
        List<String> speakers = new ArrayList<>();
        for (Session session : SessionRegistry.members()) {
            // A held seat carries no traffic.
            if (session.isAway()) continue;

            present.add(session.getId());
            long count = session.metrics.voice.sum();
            Long last = voice.put(session.getId(), count);
            if (last != null && count > last) speakers.add(session.getName());

            Channel channel = session.getChannel();
            if (!channel.isActive() || channel.pipeline().get("frameDecoder") == null) continue;

            active.add(channel);
            taps.computeIfAbsent(channel, peer -> {
                Tap tap = new Tap(session);
                peer.pipeline().addBefore("frameDecoder", null, tap);
                return tap;
            });
        }
        voice.keySet().retainAll(present);
        detachExcept(active);
        DatagramFeed.Traffic udp = DatagramFeed.current;
        if (udp != null) {
            long read = udp.incoming;
            long written = udp.outgoing;
            if (socket == udp) {
                incoming.add(read - received);
                outgoing.add(written - sent);
            }
            received = read;
            sent = written;
        }
        socket = udp;
        return new Sample(List.copyOf(speakers), incoming.sumThenReset(), outgoing.sumThenReset(), udp != null);
    }

    /** Remove handlers even on channels which outlive the administration service. */

    @Override
    public synchronized void stop() {
        chat = null;
        socket = null;
        voice.clear();
        detachExcept(Set.of());
        incoming.reset();
        outgoing.reset();
    }

    /** Netty may have already removed the handler during a disconnect. */

    private void detachExcept(Set<Channel> active) {
        taps.entrySet().removeIf(entry -> {
            Channel channel = entry.getKey();
            if (active.contains(channel)) return false;

            if (channel.eventLoop().isShuttingDown()) return true;

            channel.eventLoop().execute(() -> {
                if (channel.pipeline().context(entry.getValue()) != null) channel.pipeline().remove(entry.getValue());
            });
            return true;
        });
    }

    /** A framed outbound buffer is the server-approved echo. Observe only its sender's copy. */

    private void echo(Session session, ByteBuf bytes) {
        Consumer<Line> sink = chat;
        int size = bytes.readableBytes();
        // Length prefixes and unrelated messages cannot be chat.
        if (sink == null || size < 7 || size > 11 + Constants.MAX_CHAT_LENGTH) return;

        int offset = bytes.readerIndex();
        int packet = bytes.getUnsignedByte(offset);
        if (packet != Packets.CHAT2.ordinal() && packet != Packets.CHAT.ordinal() || bytes.getInt(offset + 1) != session.getId()) return;

        ChatText line = ChatText.read(new InputBuffer(bytes.nioBuffer(offset, size)), Constants.MAX_CHAT_LENGTH);
        if (line == null) return;

        Party party = session.getParty();
        sink.accept(new Line(session.getName(), party == null ? "" : party.getCode(), line.channel(), line.text()));
    }

    /** Counts bytes below framing and above TLS. */

    private final class Tap extends ChannelDuplexHandler {
        private final Session session;

        Tap(Session session) {
            this.session = session;
        }

        /** Forward the original buffer untouched. */

        @Override
        public void channelRead(ChannelHandlerContext context, Object message) {
            if (message instanceof ByteBuf bytes) incoming.add(bytes.readableBytes());

            context.fireChannelRead(message);
        }

        /** Chat parsing cannot hold up a game write on a slow browser. */

        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            try {
                if (message instanceof ByteBuf bytes) {
                    outgoing.add(bytes.readableBytes());
                    echo(session, bytes);
                }
            } finally {
                context.write(message, promise);
            }
        }
    }
}
