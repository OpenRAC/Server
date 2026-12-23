package com.openrac.api.utils.auth;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.net.http.ApiException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The limit on password checks at the same time.
 */

@DisplayName("Password hashing")
class PasswordsTests {
    @Test
    @DisplayName("Two active hashes and four waiters leave no room for another request")
    void testHashQueue() throws Exception {
        Passwords budget = new Passwords(2);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(6);
        List<Thread> workers = new ArrayList<>();
        try {
            for (int i = 0; i < 6; i++) workers.add(Thread.startVirtualThread(() -> budget.run(() -> hold(started, release))));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (workers.stream().anyMatch(worker -> worker.getState() == Thread.State.RUNNABLE) && System.nanoTime() < deadline) Thread.sleep(2);
            Assertions.assertEquals(4, started.getCount());
            Assertions.assertEquals(429, Assertions.assertThrows(ApiException.class, () -> budget.run(() -> true)).status);
        } finally {
            release.countDown();
            for (Thread worker : workers) worker.join();
        }
        Assertions.assertTrue(budget.run(() -> true));
    }

    /**
     * Occupies one slot until the test lets go.
     * @param started Counted down once the slot is taken.
     * @param release Opened when the slot may be freed.
     * @return Always true.
     */

    private static boolean hold(CountDownLatch started, CountDownLatch release) {
        started.countDown();

        try {
            release.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }

        return true;
    }
}
