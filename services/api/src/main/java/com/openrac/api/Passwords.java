package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;

import com.openrac.hub.Constants;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/** Both listeners share the same bcrypt budget. Only four callers may wait. */

final class Passwords {
    private static final Passwords shared = new Passwords(Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
    private final Semaphore admitted;
    private final Semaphore workers;

    Passwords(int parallelism) {
        admitted = new Semaphore(parallelism + 4);
        workers = new Semaphore(parallelism, true);
    }

    static String hash(String password) {
        return shared.run(() -> BCrypt.withDefaults().hashToString(Constants.PASSWORD_COST, password.toCharArray()));
    }

    static boolean matches(String password, String hash) {
        return shared.run(() -> BCrypt.verifyer().verify(password.toCharArray(), hash).verified);
    }

    <T> T run(Supplier<T> work) {
        if (!admitted.tryAcquire()) throw new Problem(429, "RATE_LIMITED", "Try again shortly.");

        try {
            workers.acquire();
            try {
                return work.get();
            } finally {
                workers.release();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw Problem.unavailable();
        } finally {
            admitted.release();
        }
    }
}
