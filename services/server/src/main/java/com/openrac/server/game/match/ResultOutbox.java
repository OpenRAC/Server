package com.openrac.server.game.match;

import io.netty.channel.Channel;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.values.Receipt;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.NameLog;
import com.openrac.server.database.RankingStore;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.packets.game.out.SignedResultPacket;
import com.openrac.server.system.constants.MatchConstants;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Signs and stores finished matches, and sends each copy until its receiver confirms it. One
 * worker does all of it in order, off the party and network threads.
 */

public final class ResultOutbox implements AutoCloseable {
    private static volatile ResultOutbox current;

    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    private final ResultSigner signer;
    private final RankingStore store;

    // Both by account, and only touched by the worker.
    private final Map<Long, Receiver> links = new HashMap<>();
    private final Map<Long, String> cursors = new HashMap<>(); // The last signature sent of a longer queue.

    /**
     * Opens the service on its own store.
     * @param key The key results are signed with.
     * @param store Where results and waiting copies are kept.
     */

    ResultOutbox(ServerKey key, RankingStore store) {
        this.store = store;
        signer = new ResultSigner(key);

        worker.scheduleWithFixedDelay(this::retry, MatchConstants.RESULT_RETRY_SECONDS, MatchConstants.RESULT_RETRY_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Stops retrying and closes the store.
     */

    @Override
    public void close() {
        current = null;
        worker.shutdown();

        try {
            while (!worker.awaitTermination(MatchConstants.CLOSE_LOG_SECONDS, TimeUnit.SECONDS)) Log.warning("Waiting for result storage.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }

        store.close();
    }

    /**
     * Opens the server's service, which also forgets the accounts the directory deletes.
     * @param key The key results are signed with.
     * @param path The store's file.
     * @param directory The replicated account directory.
     * @return The service.
     */

    public static ResultOutbox open(ServerKey key, Path path, NameLog directory) {
        ResultOutbox outbox = new ResultOutbox(key, new RankingStore(path, directory::getProfile));

        directory.listenDeletions(account -> outbox.execute(() -> outbox.store.delete(account)));
        current = outbox;

        return outbox;
    }

    /**
     * Sends a player or the hub what still waits for it, from now until the link closes.
     * @param account The player's account, or 0 for the hub.
     * @param game The game the player is in, or null for the hub, which keeps both games' results.
     * @param link Its authenticated connection.
     */

    public void connect(long account, OnlineGame game, Channel link) {
        Receiver receiver = new Receiver(link, game);

        worker.execute(() -> {
            links.put(account, receiver);
            cursors.remove(account);
            sendWaiting(account, receiver);
        });

        link.closeFuture().addListener(closed -> execute(() -> {
            // A newer connection may have taken its place.
            if (links.remove(account, receiver)) cursors.remove(account);
        }));
    }

    /**
     * Signs and stores a finished match, then sends it to the hub and everybody who played.
     * @param match The match.
     * @param members The players who started it.
     */

    public void submit(Match match, List<Session> members) {
        worker.execute(() -> {
            try {
                SignedResult result = signer.sign(match);

                // It names a player who asked to be deleted.
                if (!store.save(result)) return;

                deliver(result, members);
                Log.info("Result stored match=" + match.id() + " slots=" + match.roster().size() + ".");
            } catch (RuntimeException exception) {
                Log.error("Result persistence failed match=" + match.id() + " reason=" + exception + ".");
            }
        });
    }

    /**
     * Takes a receiver's word that it has a copy, which only the same connection can give.
     * @param account The player's account, or 0 for the hub.
     * @param link The connection the receipt came on.
     * @param code What became of the copy.
     * @param signature The copy's signature.
     */

    public void acknowledge(long account, Channel link, int code, byte[] signature) {
        // Receipts from newer clients may hold more.
        if (signature.length != MatchConstants.SIGNATURE_BYTES || code < 0 || code >= Receipt.values().length) return;

        worker.execute(() -> {
            Receiver receiver = links.get(account);

            // The account left, or connected again on another link.
            if (receiver == null || receiver.link() != link) return;

            Receipt receipt = Receipt.values()[code];

            // Other answers ask for the result again later.
            if (isFinal(account, receipt)) store.acknowledge(account, HexFormat.of().formatHex(signature));

            Log.debug("Result receipt account=" + account + " status=" + receipt + ".");
        });
    }

    /**
     * Sends everybody online what still waits for it.
     */

    private void retry() {
        try {
            links.forEach(this::sendWaiting);
        } catch (RuntimeException exception) {
            // An exception would end the schedule.
            Log.error("Result retry failed " + exception + ".");
        }
    }

    /**
     * Sends a new result to whoever is there now. The rest get it when they come back.
     * @param result The result.
     * @param members The players who started the match.
     */

    private void deliver(SignedResult result, List<Session> members) {
        OutgoingPacket copy = new SignedResultPacket(result);
        Receiver hub = links.get(MatchConstants.HUB_ACCOUNT);

        // A slow hub gets it with the next retry.
        if (hub != null && hub.link().isWritable()) hub.link().writeAndFlush(copy);

        for (Session session : members)
            // Older clients do not read results.
            if (session.getClient().hasExtension(CapabilityConstants.EXT_RESULTS)) session.send(copy);
    }

    /**
     * Sends a receiver the next few copies it has not confirmed.
     * @param account The player's account, or 0 for the hub.
     * @param receiver Where it is and what it reads.
     */

    private void sendWaiting(long account, Receiver receiver) {
        Channel link = receiver.link();

        // A slow receiver must not pile up copies.
        if (!link.isActive() || !link.isWritable()) return;

        List<SignedResult> batch = store.getWaiting(account, receiver.game(), cursors.getOrDefault(account, ""), MatchConstants.RESULT_BATCH);

        for (SignedResult result : batch) {
            link.writeAndFlush(new SignedResultPacket(result));
            Log.debug("Result retry match=" + result.match().id() + " account=" + account + ".");
        }

        // A short batch was the end of the queue, so start over.
        cursors.put(account, batch.size() == MatchConstants.RESULT_BATCH ? batch.getLast().signature() : "");
    }

    /**
     * Runs a task after the ones before it, unless the service is closing.
     * @param task The task.
     */

    private void execute(Runnable task) {
        // The outbox closes before the last links do.
        if (!worker.isShutdown()) worker.execute(task);
    }

    /**
     * Tells whether a receipt ends the retries. A player whose client does not trust this server
     * yet may still take the copy later.
     * @param account The player's account, or 0 for the hub.
     * @param receipt The receipt.
     * @return Whether the receiver needs no other copy.
     */

    private static boolean isFinal(long account, Receipt receipt) {
        return switch (receipt) {
            case STORED, DUPLICATE -> true;
            // The hub's word on these is final.
            case DELETED, CONFLICT -> account == MatchConstants.HUB_ACCOUNT;
            default -> false;
        };
    }

    /**
     * @return The server's service, or null before it started.
     */

    public static ResultOutbox getCurrent() {
        return current;
    }

    /**
     * @return The public key results carry.
     */

    public String getIssuer() {
        return signer.getIssuer();
    }

    /**
     * @return The local ranking of every result.
     */

    public RankingStore getStore() {
        return store;
    }

    /**
     * Where a receiver's copies go.
     * @param link Its connection.
     * @param game The game whose results it reads, or null for all.
     */

    private record Receiver(Channel link, OnlineGame game) {}
}
