package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.utils.auth.TestKeys;

import java.security.GeneralSecurityException;
import java.util.Base64;

/**
 * Checks a home that two of its player's devices write to.
 */

public class HomeRequestsTests extends HomeFixture {

    @Nested
    @DisplayName("Revision Tests")
    class RevisionTests {

        @Test
        @DisplayName("Profiles, concurrent devices and tombstones")
        public void testDevices() throws GeneralSecurityException {
            TestKeys other = linkDevice();
            String profile = signed(device, "profile", 1, "4e69636b;hub.test:7177");

            request(profile);
            refuse(profile);
            refuse(signed(other, "profile", 1, "4e69636b;elsewhere:7177"));
            refuse(signed(device, "profile", 2, "x".repeat(4096)));
            refuse(signed(device, "profile", 2, "4e69636b;a:1,b:1,c:1,d:1"));

            String blob = signed(other, "blob", 2, Base64.getEncoder().encodeToString(new byte[80]));

            request(blob);
            request(signed(device, "clear", 3, ""));
            reopenDirectory();
            refuse(blob);

            Assertions.assertTrue(request(signed(other, "fetch", now, "01".repeat(16))).contains("|clear|3|"));
            Assertions.assertEquals(3, view(device).blob());
        }

        /**
         * @return Another device of the first player.
         * @throws GeneralSecurityException If its key cannot be created.
         */

        private TestKeys linkDevice() throws GeneralSecurityException {
            TestKeys other = TestKeys.create();
            String pair = TestKeys.sign("openrac-pair-v1:" + other.publicKey() + ":" + now, other);
            String code = directory.request("pair:" + pair.substring("openrac-pair-v1:".length()), "", now);

            Assertions.assertEquals(other.publicKey(), directory.request("find:" + code, "", now));

            change(root + ":3:link:" + device.publicKey() + ":" + other.publicKey() + ":0", device, now);
            return other;
        }
    }
}
