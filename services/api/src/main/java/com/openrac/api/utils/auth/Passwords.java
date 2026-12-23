package com.openrac.api.utils.auth;

import at.favre.lib.crypto.bcrypt.BCrypt;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.common.system.constants.AccountConstants;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Hashes and checks passwords, never more at once than half the processors can take. Staff and website
 * sign-ins share that limit, so a flood of either cannot stall the service.
 */

public final class Passwords {
    private static final Passwords shared = new Passwords(Math.max(2, Runtime.getRuntime().availableProcessors() / 2));

    private final Semaphore admitted;
    private final Semaphore workers;

    /**
     * @param parallelism How many hashes run at once.
     */

    public Passwords(int parallelism) {
        admitted = new Semaphore(parallelism + AuthConstants.QUEUED_HASHES);
        workers = new Semaphore(parallelism, true);
    }

    /**
     * @param password A new password.
     * @return Its bcrypt hash.
     */

    public static String hash(String password) {
        return shared.run(() -> BCrypt.withDefaults().hashToString(AccountConstants.PASSWORD_COST, password.toCharArray()));
    }

    /**
     * @param password What was typed.
     * @param hash A bcrypt hash.
     * @return Whether they belong together.
     */

    public static boolean matches(String password, String hash) {
        return shared.run(() -> BCrypt.verifyer().verify(password.toCharArray(), hash).verified);
    }

    /**
     * Waits for a free processor, or refuses when too many already wait.
     * @param work The hashing.
     * @param <T> What it returns.
     * @return What it returned.
     */

    public <T> T run(Supplier<T> work) {
        if (!admitted.tryAcquire()) throw ApiException.limited("Try again shortly.");

        try {
            workers.acquire();
            try {
                return work.get();
            } finally {
                workers.release();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw ApiException.unavailable();
        } finally {
            admitted.release();
        }
    }
}
