package com.openrac.server.results;

import io.netty.channel.Channel;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Match;
import com.openrac.server.Session;
import com.openrac.utils.logger.Log;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** One ordered worker keeps signing, persistence and retry scans off the party and Netty threads. */
public final class ResultOutbox implements AutoCloseable {
    private static volatile ResultOutbox current;
    private final ResultSigner signer;
    private final RankingStore store;
    private final Map<Long, Channel> links = new HashMap<>();
    private final Map<Long, String> cursor = new HashMap<>();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());

    /** @return The active delivery service or null before startup. */

    public static ResultOutbox current() {
        return current;
    }

    /**
     * @param key Region signing identity.
     * @param path Durable delivery store.
     * @param directory Replicated account journal.
     * @return The active delivery service tracking directory deletions.
     */

    public static ResultOutbox open(ServerKey key, Path path, NameLog directory) {
        ResultOutbox service = new ResultOutbox(key, new RankingStore(path, directory::profile));
        directory.onDeletion(account -> {
            if (!service.worker.isShutdown()) service.worker.execute(() -> service.store.delete(account));
        });
        current = service;
        return service;
    }

    ResultOutbox(ServerKey key, RankingStore store) {
        signer = new ResultSigner(key);
        this.store = store;
        worker.scheduleWithFixedDelay(() -> {
            try {
                links.forEach(this::send);
            } catch (RuntimeException e) {
                Log.error("Result retry failed " + e + ".");
            }
        }, 15, 15, TimeUnit.SECONDS);
    }

    /** @return The region's public signing identity. */

    public String issuer() {
        return signer.key().publicKey();
    }

    /** @return The local verified ranking store. */

    public RankingStore store() {
        return store;
    }

    /** A registered hub or a proven player. Reconnects resume the durable queue. */
    public void connect(long account, Channel channel) {
        worker.execute(() -> {
            links.put(account, channel);
            cursor.remove(account);
            send(account, channel);
        });
        channel.closeFuture().addListener(ignored -> {
            if (!worker.isShutdown()) worker.execute(() -> {
                if (links.remove(account, channel)) cursor.remove(account);
            });
        });
    }

    /**
     * Queues signing and delivery to the hub and participants.
     * @param match Corroborated match.
     * @param members Starting sessions.
     */

    public void submit(Match match, List<Session> members) {
        worker.execute(() -> {
            try {
                SignedResult result = signer.sign(match);
                if (!store.save(result)) return;
                OutgoingPacket copy = packet(result);
                Channel hub = links.get(0L);
                if (hub != null && hub.isWritable()) hub.writeAndFlush(copy);
                for (Session session : members)
                    if ((session.extensions() & Opcodes.EXT_RESULTS) != 0) session.send(copy);
                Log.info("Result stored match=" + match.id() + " slots=" + match.roster().size() + ".");
            } catch (RuntimeException e) {
                Log.error("Result persistence failed match=" + match.id() + " reason=" + e + ".");
            }
        });
    }

    private OutgoingPacket packet(SignedResult result) {
        OutgoingPacket packet = new OutgoingPacket(Packets.RESULTS.ordinal(), Opcodes.Results.SIGNED_RESULT.ordinal());
        packet.writeBytes(result.bytes());
        return packet;
    }

    private void send(long account, Channel link) {
        if (!link.isActive() || !link.isWritable()) return;
        List<SignedResult> batch = store.pending(account, cursor.getOrDefault(account, ""), 4);
        for (SignedResult result : batch) {
            link.writeAndFlush(packet(result));
            Log.debug("Result retry match=" + result.match().id() + " account=" + account + ".");
        }
        cursor.put(account, batch.size() == 4 ? batch.getLast().signature() : "");
    }

    /** Only the authenticated destination can retire its copy. Untrusted issuers may be pinned later. */
    public void receipt(long account, Channel channel, int code, byte[] signature) {
        if (signature.length != 64 || code < 0 || code >= Opcodes.Receipt.values().length) return;
        worker.execute(() -> {
            if (links.get(account) != channel) return;
            Opcodes.Receipt status = Opcodes.Receipt.values()[code];
            if (status == Opcodes.Receipt.STORED || status == Opcodes.Receipt.DUPLICATE
                    || account == 0 && (status == Opcodes.Receipt.DELETED || status == Opcodes.Receipt.CONFLICT))
                store.acknowledge(account, HexFormat.of().formatHex(signature));
            Log.debug("Result receipt account=" + account + " status=" + status + ".");
        });
    }

    /** Stops retries and closes durable storage. */

    @Override
    public void close() {
        current = null;
        worker.shutdown();
        try {
            while (!worker.awaitTermination(5, TimeUnit.SECONDS)) Log.warning("Waiting for result storage.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        store.close();
    }
}
