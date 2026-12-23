package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebRequest;

import java.util.List;

/**
 * Checks how often one player and one network may write to homes or read a password backup.
 */

public class SocialLimitsTests extends HomeFixture {

    @Nested
    @DisplayName("Budget Tests")
    class BudgetTests {

        @Test
        @DisplayName("Social writes share a root across devices and a network across roots")
        public void testNetworks() {
            SocialLimits limits = new SocialLimits();

            for (String address : List.of("2001:db8:1:2::1", "192.0.2.1")) {
                for (int i = 0; i < 4; i++) limits.take("write", address + i, address, now, 1);

                String same = address.contains(":") ? "2001:db8:1:2::99" : address;

                Assertions.assertThrows(IllegalArgumentException.class, () -> limits.take("write", "fresh", same, now, 1));
                Assertions.assertThrows(IllegalArgumentException.class, () -> limits.take("write", address + 1, "192.0.2.3", now, 1));

                limits.take("backup", address + 1, same, now, 1);
                limits.take("write", address + 1, same, now + 60, 1);
            }
        }

        @Test
        @DisplayName("Signed and website invites share elapsed send time and a rolling write budget")
        public void testSharedWrites() {
            now += 60;
            request(signed(device, "invite", 1, friend + "," + (now + 1)));
            now += 2;

            WebRequest invite = new WebRequest(WebOperation.INVITE, log.getProfile(root).id(), log.getProfile(friend).id(), "192.0.2.1", "");

            ticks = INVITATION_TICKS - 1;

            Assertions.assertEquals("quota", directory.web(invite, now).result());

            ticks++;

            Assertions.assertEquals("ok", directory.web(invite, now).result());

            // All three verified attempts spent write credits, including the refused send.
            for (int revision = 3; revision <= 29; revision++) request(signed(device, "visible", revision, "1"));

            Assertions.assertEquals("quota", refuse(signed(device, "visible", 30, "1")));
            Assertions.assertEquals(29, view(device).revision());

            now += 60;
            request(signed(device, "visible", 30, "1"));
        }

        @Test
        @DisplayName("Lookup aliases share the backup budget and ordinary reads stay open")
        public void testBackups() {
            request(signed(device, "backup", 1, password.publicKey() + KEY_BACKUP));

            for (int i = 0; i < 5; i++) Assertions.assertTrue(request("lookup:" + root).contains(KEY_BACKUP));

            Assertions.assertEquals("quota", refuse("lookup:Nick"));

            for (int i = 0; i < 35; i++) request("lookup:" + friend);

            now += 60;

            Assertions.assertTrue(request("lookup:Nick").contains(KEY_BACKUP));

            for (int i = 2; i <= 31; i++) request(signed(device, "visible", i, "1"));

            refuse(signed(device, "visible", 32, "1"));

            Assertions.assertEquals(31, view(device).revision());
            Assertions.assertEquals("quota", refuse(signed(device, "receipt", now, "00")));
        }
    }
}
