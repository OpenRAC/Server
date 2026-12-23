package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Checks how many wrong passwords a player and an address may give, and when they may try again.
 */

@DisplayName("Passwords Tests")
class PasswordsTests {
    private final String password = UUID.randomUUID().toString().substring(0, 24);
    private final String incorrect = UUID.randomUUID().toString().substring(0, 24);

    @Test
    @DisplayName("Passwords share nat budget and expire")
    void testBudgets() {
        Passwords lock = new Passwords(password);
        for (int i = 0; i < 20; i++) {
            long now = i;
            String key = "k" + (i / 5);
            Assertions.assertEquals(Opcodes.Error.ROOM_PASSWORD, lock.check(key, "ip", incorrect, () -> now));
            // The key is locked now, though its address is not.
            if (i == 4) {
                Assertions.assertEquals(Opcodes.Error.TRY_LATER, lock.check(key, "other", password, () -> now));
                Assertions.assertNull(lock.check("friend", "ip", password, () -> now));
            }
        }
        Assertions.assertEquals(Opcodes.Error.TRY_LATER, lock.check("friend", "ip", password, () -> 20));
        Assertions.assertEquals(Opcodes.Error.TRY_LATER, lock.check("k0", "other", password, () -> 600_003));
        Assertions.assertNull(lock.check("k0", "other", password, () -> 600_004));
        Assertions.assertEquals(Opcodes.Error.TRY_LATER, lock.check("friend", "ip", password, () -> 600_018));
        Assertions.assertNull(lock.check("k0", "ip", password, () -> 600_019));
    }

    @Test
    @DisplayName("The full lock starts when the fifth derivation fails")
    void testFinishTime() {
        Passwords lock = new Passwords(password);
        for (int i = 0; i < 4; i++) {
            long now = i;
            lock.check("slow", "network", incorrect, () -> now);
        }
        AtomicLong ticks = new AtomicLong(500);
        Assertions.assertEquals(Opcodes.Error.ROOM_PASSWORD, lock.check("slow", "network", incorrect, () -> ticks.getAndAdd(50)));
        Assertions.assertEquals(Opcodes.Error.TRY_LATER, lock.check("slow", "network", password, () -> 600_549));
        Assertions.assertNull(lock.check("slow", "network", password, () -> 600_550));
    }
}
