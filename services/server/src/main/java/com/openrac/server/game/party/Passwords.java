package com.openrac.server.game.party;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.Utils;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.AdmissionConstants;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * The password of the server or of one party, of which only a salted digest is kept. Checking one
 * takes long enough to stall a lock or an event loop, so it runs on one of a few virtual threads,
 * and every wrong guess on this server draws from the same budget.
 */

public final class Passwords {
    private static final SecureRandom random = new SecureRandom();
    private static final Semaphore workers = new Semaphore(AdmissionConstants.PASSWORD_WORKERS);
    private static final GuessBudget guesses = new GuessBudget();

    private final byte[] salt = new byte[AdmissionConstants.PASSWORD_SALT_BYTES];
    private final byte[] digest;

    /**
     * Digests a password, which takes a while.
     * @param secret The password.
     */

    public Passwords(String secret) {
        random.nextBytes(salt);
        digest = derive(secret);
    }

    /**
     * Runs slow password work off the caller's thread, unless too much of it runs already.
     * @param session The session it is for, which must still be connected when it starts.
     * @param task The work.
     * @return Whether it was started.
     */

    public static boolean compute(Session session, Runnable task) {
        // Waiting for a worker would stall the caller.
        if (!workers.tryAcquire()) return false;

        Thread.startVirtualThread(() -> {
            try {
                // A player that left needs no answer.
                if (session.getChannel().isActive()) task.run();
            } finally {
                workers.release();
            }
        });

        return true;
    }

    /**
     * Runs a slow password check off the caller's thread.
     * @param session The session it is for.
     * @param task The check, which returns the error to send, or null.
     * @param done Takes that error, or TRY_LATER at once when too many run already.
     */

    public static void compute(Session session, Supplier<Opcodes.Error> task, Consumer<Opcodes.Error> done) {
        // The caller answers either way.
        if (!compute(session, () -> done.accept(task.get()))) done.accept(Opcodes.Error.TRY_LATER);
    }

    /**
     * Checks a session's guess off the caller's thread.
     * @param session The session guessing.
     * @param secret Its guess.
     * @param done Takes the error to send, or null for a right guess.
     */

    public void verify(Session session, String secret, Consumer<Opcodes.Error> done) {
        // A password is never taken over an open link.
        if (!AdmissionRules.isSecure(session)) {
            done.accept(Opcodes.Error.SECURE_ONLY);
            return;
        }

        compute(session, () -> check(session, secret), done);
    }

    /**
     * Checks a session's guess on this thread, which must be a worker.
     * @param session The session guessing.
     * @param secret Its guess.
     * @return The error to send, or null for a right guess.
     */

    public Opcodes.Error check(Session session, String secret) {
        return check(session.getSubject(), Utils.getAddress(session.getChannel().remoteAddress()), secret, Clock::now);
    }

    /**
     * Checks a guess within the budget of a player and an address.
     * @param subject The player's subject.
     * @param address The player's address.
     * @param secret The guess.
     * @param clock Reads the time, once before and once after the slow digest.
     * @return The error to send, or null for a right guess.
     */

    Opcodes.Error check(String subject, String address, String secret, LongSupplier clock) {
        GuessBudget.Guess guess = guesses.reserve(subject, address, clock.getAsLong());

        // Nothing is digested for a player with no guess left.
        if (guess == null) return Opcodes.Error.TRY_LATER;

        boolean correct = false;

        try {
            correct = MessageDigest.isEqual(digest, derive(secret));

            return correct ? null : Opcodes.Error.ROOM_PASSWORD;
        } finally {
            guesses.settle(guess, correct, clock.getAsLong());
        }
    }

    /**
     * @param secret A password.
     * @return Its digest with this password's salt.
     */

    private byte[] derive(String secret) {
        PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, AdmissionConstants.PASSWORD_ITERATIONS, AdmissionConstants.PASSWORD_KEY_BITS);

        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException missing) {
            // Every Java runtime ships this algorithm.
            throw new IllegalStateException(missing);
        } finally {
            spec.clearPassword();
        }
    }
}
