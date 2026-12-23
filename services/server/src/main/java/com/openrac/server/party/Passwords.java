package com.openrac.server.party;

import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.Opcodes;
import com.openrac.server.Session;
import com.openrac.utils.Clock;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Shared rolling failure budget for server and room passwords, including reconnects. */
final class Passwords {
    private static final SecureRandom random = new SecureRandom();
    private static final Semaphore workers = new Semaphore(8);
    private static final Map<String, Attempts> failures = new HashMap<>();
    private static final int WINDOW = 600_000;
    private final byte[] salt = new byte[16];
    private final byte[] verifier;

    Passwords(String secret) {
        random.nextBytes(salt);
        verifier = derive(secret);
    }

    private byte[] derive(String secret) {
        PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, 120_000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException missing) {
            throw new IllegalStateException(missing);
        } finally {
            spec.clearPassword();
        }
    }

    /** Never stall the membership lock or the Netty event loop doing a password derivation. */
    static boolean compute(Session session, Runnable task) {
        if (!workers.tryAcquire()) return false;
        Thread.startVirtualThread(() -> {
            try {
                if (session.getChannel().isActive()) task.run();
            } finally {
                workers.release();
            }
        });
        return true;
    }

    static void compute(Session session, Supplier<Opcodes.Error> task, Consumer<Opcodes.Error> done) {
        if (!compute(session, () -> done.accept(task.get()))) done.accept(Opcodes.Error.TRY_LATER);
    }

    /** Reserve a failure before expensive work to bound simultaneous guesses. Refund success. */
    void verify(Session session, String secret, Consumer<Opcodes.Error> done) {
        if (!AdmissionPolicy.secure(session)) {
            done.accept(Opcodes.Error.SECURE_ONLY);
            return;
        }
        compute(session, () -> check(session, secret), done);
    }

    Opcodes.Error check(Session session, String secret) {
        return check(AdmissionPolicy.identity(session), Admin.address(session.getChannel().remoteAddress()), secret, Clock::now);
    }

    Opcodes.Error check(String key, String ip, String secret, long now) {
        return check(key, ip, secret, () -> now);
    }

    Opcodes.Error check(String key, String ip, String secret, java.util.function.LongSupplier clock) {
        Attempts actor;
        Attempts network;
        synchronized (failures) {
            long now = clock.getAsLong();
            failures.values().removeIf(bucket -> bucket.expire(now));
            if (failures.size() >= 32768) return Opcodes.Error.TRY_LATER;
            actor = failures.computeIfAbsent("key/" + key, ignored -> new Attempts(5));
            network = failures.computeIfAbsent("ip/" + ip, ignored -> new Attempts(20));
            if (actor.full(now) || network.full(now)) return Opcodes.Error.TRY_LATER;
            actor.pending++;
            network.pending++;
        }
        boolean correct = false;
        try {
            correct = MessageDigest.isEqual(verifier, derive(secret));
            return correct ? null : Opcodes.Error.ROOM_PASSWORD;
        } finally {
            synchronized (failures) {
                long now = clock.getAsLong();
                actor.complete(correct, now);
                network.complete(correct, now);
            }
        }
    }

    /** A pending check reserves a slot but only confirmed failures start lockout. */
    private static final class Attempts {
        private final int limit;
        private final ArrayDeque<Long> times = new ArrayDeque<>();
        private int pending;
        private long until = Long.MIN_VALUE;

        Attempts(int limit) {
            this.limit = limit;
        }

        boolean expire(long now) {
            times.removeIf(time -> now - time >= WINDOW);
            return pending == 0 && times.isEmpty() && now >= until;
        }

        boolean full(long now) {
            return now < until || pending + times.size() >= limit;
        }

        void complete(boolean correct, long now) {
            pending--;
            if (correct) return;
            expire(now);
            times.addLast(now);
            if (times.size() == limit) until = now + WINDOW;
        }
    }
}
