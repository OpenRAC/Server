package com.openrac.server.party;

import com.openrac.net.packets.Opcodes;
import com.openrac.server.Session;
import com.openrac.utils.Clock;

import io.netty.handler.ssl.SslHandler;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Shared rolling failure budget for server and room passwords, including reconnects. */
final class Passwords {
    private static final SecureRandom random = new SecureRandom();
    private static final Semaphore workers = new Semaphore(8);
    private static final Map<String, ArrayDeque<Long>> failures = new HashMap<>();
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

    static boolean secure(Session session) {
        SslHandler tls = session.getChannel().pipeline().get(SslHandler.class);
        return tls != null && tls.handshakeFuture().isSuccess();
    }

    /** Never stall the membership lock or the Netty event loop doing a password derivation. */
    static void compute(Session session, Runnable task) {
        if (!workers.tryAcquire()) {
            AdmissionPolicy.refuse(session, Opcodes.Error.TRY_LATER);
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                task.run();
            } finally {
                workers.release();
            }
        });
    }

    /** Reserve a failure before expensive work to bound simultaneous guesses. Refund success. */
    void verify(Session session, String secret, Consumer<Opcodes.Error> done) {
        if (!secure(session)) {
            done.accept(Opcodes.Error.SECURE_ONLY);
            return;
        }
        String key = AdmissionPolicy.identity(session);
        String ip = com.openrac.net.packets.model.Admin.address(session.getChannel().remoteAddress());
        compute(session, () -> done.accept(check(key, ip, secret, Clock.now())));
    }

    Opcodes.Error check(String key, String ip, String secret, long now) {
        synchronized (failures) {
            failures.values().removeIf(times -> {
                while (!times.isEmpty() && now - times.peekFirst() >= WINDOW) times.removeFirst();
                return times.isEmpty();
            });
            if (failures.size() >= 32768 || full(key, 5) || full(ip, 20)) return Opcodes.Error.TRY_LATER;
            for (String bucket : new String[]{key, ip}) failures.computeIfAbsent(bucket, _ -> new ArrayDeque<>()).add(now);
        }
        if (!MessageDigest.isEqual(verifier, derive(secret))) return Opcodes.Error.ROOM_PASSWORD;
        synchronized (failures) {
            for (String bucket : new String[]{key, ip}) {
                ArrayDeque<Long> times = failures.get(bucket);
                if (times != null) times.removeFirstOccurrence(now);
            }
        }
        return null;
    }

    private static boolean full(String bucket, int limit) {
        return failures.containsKey(bucket) && failures.get(bucket).size() >= limit;
    }
}
