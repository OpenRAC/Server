package com.openrac.server;

import io.netty.channel.Channel;

import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.accounts.identity.NameLog;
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

    /**
     * Starts polling the hub for name log pages when this server follows a directory.
     * @param channel Newly registered hub link.
     */

    public static void subscribe(Channel channel) {
        // Private servers do not follow a directory without an explicit pin.
        if (AccountController.directory() != null || !PlayerKeys.valid(Environment.getString("NAMES_HUB_KEY", ""))) return;

        ScheduledFuture<?> poll = worker.scheduleWithFixedDelay(() -> request(channel), 0, 10, TimeUnit.MINUTES);

        channel.closeFuture().addListener(ignored -> poll.cancel(false));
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
            if (pending != channel) return;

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
        if (!channel.isActive() || AccountController.directory() != null || !PlayerKeys.valid(Environment.getString("NAMES_HUB_KEY", ""))
                || pending == channel && System.nanoTime() - requested < TimeUnit.SECONDS.toNanos(30)) return;

        OutputBuffer payload = new OutputBuffer();

        payload.writeLong(current().size());
        pending = channel;
        requested = System.nanoTime();
        channel.writeAndFlush(new HubPacket(Opcodes.Hub.NAMES, payload));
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
