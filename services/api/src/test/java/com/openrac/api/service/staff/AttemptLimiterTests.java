package com.openrac.api.service.staff;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.WebTestBase;

import java.util.List;
import java.util.Map;

/**
 * What failed staff sign-ins cost.
 */

@DisplayName("Attempt limits")
class AttemptLimiterTests extends WebTestBase {
    @Test
    @DisplayName("Failures are charged to the whole IPv6 subscriber")
    void testIpv6() {
        Map<String, String> attempt = Map.of("challenge", "missing", "code", "bad");
        for (int i = 0; i < 30; i++) {
            address = "2001:db8::" + i;
            request(401, "POST", "/auth/totp", attempt);
        }

        address = "2001:db8::99";
        request(429, "POST", "/auth/totp", attempt);

        for (String other : List.of("2001:db8:0:1::1", "192.0.2.1", "192.0.2.2")) {
            address = other;
            request(401, "POST", "/auth/totp", attempt);
        }
    }
}
