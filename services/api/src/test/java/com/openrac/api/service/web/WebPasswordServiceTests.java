package com.openrac.api.service.web;

import at.favre.lib.crypto.bcrypt.BCrypt;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.WebTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.Passwords;
import com.openrac.api.utils.auth.Secrets;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Staff and player password checks at the same time.
 */

@DisplayName("Password checks")
class WebPasswordServiceTests extends WebTestBase {
    @Test
    @DisplayName("Staff writes proceed during concurrent panel and player bcrypt checks and stale proofs fail")
    void testHashConcurrency() throws Exception {
        register("River");
        accounts.getAccounts().insert("Clank", null);
        String rotated = Passwords.hash(Secrets.createToken());
        String verifier = BCrypt.withDefaults().hashToString(13, password.toCharArray());
        accounts.getReservations().updateCredential(1, verifier, Instant.now());
        storage.getSql().update("UPDATE web_credentials SET password_hash = ?", verifier);
        StaffGrants.grant(storage, 1, Role.OWNER);
        String staff = createStaffSession(1);
        List<Thread> workers = new ArrayList<>();
        List<FutureTask<ApiResponse>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                boolean panel = i % 2 == 0;
                String path = panel ? "/v1/auth/login" : "/v1/web/login";
                String body = JsonUtils.toJson(Map.of(panel ? "username" : "name", "River", "password", password));
                FutureTask<ApiResponse> task = new FutureTask<>(() -> api.handle("POST", path, address, "", true, body, ORIGIN));
                results.add(task);
                workers.add(Thread.startVirtualThread(task));
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (workers.stream().filter(this::isHashing).count() < 2 && System.nanoTime() < deadline) Thread.sleep(2);
            Assertions.assertTrue(workers.stream().anyMatch(this::isHashing));
            bearer = staff;
            post("/players/2/notes", Map.of("note", "Review"));
            Assertions.assertTrue(workers.stream().filter(this::isHashing).count() >= 2);
            storage.getSql().update("UPDATE web_credentials SET password_hash = ?", rotated);
            for (FutureTask<ApiResponse> result : results) Assertions.assertEquals(401, result.get(5, TimeUnit.SECONDS).status());
        } finally {
            for (Thread worker : workers) worker.join();
        }
    }

    /**
     * @param thread A sign-in.
     * @return Whether bcrypt runs on it now.
     */

    private boolean isHashing(Thread thread) {
        return Arrays.stream(thread.getStackTrace()).anyMatch(frame -> frame.getClassName().startsWith("at.favre.lib.crypto.bcrypt."));
    }
}
