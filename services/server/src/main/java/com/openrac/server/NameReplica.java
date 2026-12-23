package com.openrac.server;

import io.netty.channel.Channel;

import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.NameSnapshot;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.HubPacket;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * One ordered worker verifies the hub feed off the packet loop.
 */

public final class NameReplica {
    private static final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());

    private static volatile NameLog replica;
    private static Channel pending;
    private static long requested;
    private static Channel source;
    private static boolean bootstrap;
    private static NameSnapshot download;

    /**
     * Starts polling the hub for name log pages when this server follows a directory.
     * @param channel Newly registered hub link.
     */

    public static void subscribe(Channel channel, boolean snapshots) {
        // Private servers do not follow a directory without an explicit pin.
        if (AccountController.directory() != null || !PlayerKeys.valid(Environment.getString("NAMES_HUB_KEY", ""))) return;

        worker.execute(() -> {
            source = channel;
            bootstrap = snapshots;
            pending = null;
            download = null;
        });
        ScheduledFuture<?> poll = worker.scheduleWithFixedDelay(() -> request(channel), 0, 10, TimeUnit.MINUTES);

        channel.closeFuture().addListener(ignored -> {
            poll.cancel(false);
            worker.execute(() -> {
                if (source != channel) return;
                source = null;
                pending = null;
                download = null;
            });
        });
    }

    /** Accept only the requested checkpoint from this registration. */
    public static void snapshot(Channel channel, InputBuffer payload) {
        worker.execute(() -> {
            if (pending != channel || download == null || !channel.isActive()) return;
            try {
                requested = System.nanoTime();
                if (!download.accept(payload, current())) return;
                bootstrap = false;
                download = null;
                pending = null;
                request(channel);
            } catch (RuntimeException invalid) {
                download = null;
                pending = null;
                Log.warning("Rejected the name snapshot. Check NAMES_HUB_KEY. Will retry.");
            }
        });
    }

    /**
     * Requests a page after the hub reports new entries.
     * @param channel Link reporting new entries.
     */

    public static void refresh(Channel channel) {
        worker.execute(() -> request(channel));
    }

    /**
     * Verifies and appends one page of the hub's name log.
     * @param channel The registered hub link.
     * @param payload Ordered page, already detached from Netty's buffer.
     */

    public static void receive(Channel channel, InputBuffer payload) {
        worker.execute(() -> {
            // Ignore unsolicited pages and replies from a replaced connection.
            if (pending != channel || download != null || !channel.isActive()) return;

            pending = null;
            try {
                long last = payload.readLong();
                NameLog log = current();

                // A short or empty page must never trigger a request loop.
                if (last < log.size() || last > log.size() && payload.size() == 0) throw new IllegalArgumentException();

                while (payload.size() > 0) {
                    // A page must not carry entries beyond its stated size.
                    if (log.size() >= last) throw new IllegalArgumentException();
                    log.accept(payload.readString());
                }

                // Ask for another page only after verifying this one.
                if (log.size() < last) request(channel);
            } catch (RuntimeException invalid) {
                Log.warning("Rejected an invalid name log page from the hub.");
            }
        });
    }

    /**
     * Asks the hub for the next name log page, unless one is already on its way.
     * @param channel The server's existing registered link.
     */

    private static void request(Channel channel) {
        // Combine notifications while a page is already on its way.
        if (source != channel || !channel.isActive() || AccountController.directory() != null || !PlayerKeys.valid(Environment.getString("NAMES_HUB_KEY", ""))
                || pending == channel && System.nanoTime() - requested < TimeUnit.SECONDS.toNanos(30)) return;

        pending = channel;
        requested = System.nanoTime();
        if (bootstrap && current().size() == 0) {
            download = new NameSnapshot();
            channel.writeAndFlush(new HubPacket(Opcodes.Hub.NAME_SNAPSHOT));
            return;
        }
        OutputBuffer payload = new OutputBuffer();
        payload.writeLong(current().size());
        channel.writeAndFlush(new HubPacket(Opcodes.Hub.NAMES, payload));
    }

    /** Stop before official registration if the local directory cannot be trusted. */
    public static void requireOfficial() {
        Directory local = AccountController.directory();
        requireOfficial(Environment.getString("NAMES_HUB_KEY", ""), local == null ? null : local.getKey().publicKey(), NameReplica::current);
    }

    /** Check the combined hub's signing key before opening its listeners. */
    static void requireOfficialKey(String hub) {
        checkPin(Environment.getString("NAMES_HUB_KEY", ""), hub);
    }

    private static void checkPin(String pin, String hub) {
        if (PlayerKeys.valid(pin) && (hub == null || pin.equals(hub))) return;
        String reason = "Set NAMES_HUB_KEY to the hub public key and NAMES_INDEX to the local name replica.";
        Log.error(reason);
        throw new IllegalStateException(reason);
    }

    static void requireOfficial(String pin, String hub, java.util.function.Supplier<NameLog> open) {
        checkPin(pin, hub);
        try {
            open.get().size();
        } catch (RuntimeException failure) {
            String reason = "Set NAMES_HUB_KEY to the hub public key and NAMES_INDEX to a readable, writable replica. Check NAMES_SNAPSHOT if set.";
            Log.error(reason);
            throw new IllegalStateException(reason, failure);
        }
    }

    /**
     * @return The local log, including the hub's own in single-process mode.
     */

    public static synchronized NameLog current() {
        Directory local = AccountController.directory();

        // Single-process mode sees every committed change immediately.
        if (local != null) return local.getLog();

        // Offline logins keep using the last verified index.
        if (replica != null) return replica;

        String pin = Environment.getString("NAMES_HUB_KEY", "");
        String snapshot = Environment.getString("NAMES_SNAPSHOT", "");
        // Unlisted private servers can check initial device certificates locally.
        Path path = PlayerKeys.valid(pin) ? Path.of(Environment.getString("NAMES_INDEX", "names.mv")) : null;
        NameLog opened = new NameLog(pin, Directory.admins(), path);

        try {
            // The optional checkpoint must be signed by the pinned hub.
            if (opened.size() == 0 && !snapshot.isEmpty()) opened.restore(Files.readAllLines(Path.of(snapshot)));
        } catch (IOException | RuntimeException exception) {
            opened.close();
            throw new IllegalStateException("Invalid name snapshot.", exception);
        }

        replica = opened;
        return replica;
    }
}
