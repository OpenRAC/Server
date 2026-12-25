package com.openrac.hub.directory;

import at.favre.lib.crypto.bcrypt.BCrypt;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.model.players.NameRemoval;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.PlayerFixture;

import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;

/**
 * Checks the names, devices and accounts a launcher changes through the directory.
 */

public class DirectoryTests extends PlayerFixture {

    @Nested
    @DisplayName("Name Tests")
    class NameTests {

        @Test
        @DisplayName("First owner wins, including lookalikes and retained names")
        public void testConflict() {
            submit(START, 1);
            submit(CLAIM_NICK, 2);
            submit(5, 3);

            Assertions.assertEquals("taken", check("NICK", "", 4));
            Assertions.assertEquals("close", check("N1ck", "", 4));
            Assertions.assertThrows(IllegalArgumentException.class, () -> submit(6, 4));

            submit(RENAME_NEWNICK, 5);

            Assertions.assertEquals("free", check("Nick", root, 6));
            Assertions.assertEquals("taken", check("Nick", "", 6));
            Assertions.assertEquals("free", check("Nick", "", 2592005));

            submit(RENAME_NICK, 2592005);

            Assertions.assertEquals("Nick", log.getProfile(root).name());
        }

        @Test
        @DisplayName("An account without a name shows as a player, and nobody may claim that label")
        public void testUnnamed() {
            submit(START, 1);

            String label = log.getProfile(root).getDisplayName();

            Assertions.assertEquals("Player #" + root.substring(0, 4).toUpperCase(Locale.ROOT), label);
            Assertions.assertEquals("invalid", check(label, "", 2));
            Assertions.assertEquals("invalid", check("P1ayer #1", "", 2));
            Assertions.assertEquals("free", check("Player One", "", 2));
        }

        @Test
        @DisplayName("The previous owner may undo a rename during the hold")
        public void testUndo() {
            submit(START, 1);
            submit(CLAIM_NICK, 2);
            submit(RENAME_NEWNICK, 3);

            Assertions.assertEquals("free", directory.request("check:4e69636b:" + root, "", 4));

            submit(RENAME_NICK, 4);

            Assertions.assertEquals("Nick", log.getProfile(root).name());
            Assertions.assertEquals("", log.getProfile(root).previous());
            Assertions.assertEquals(3, log.getProfile(root).renamed());
            Assertions.assertEquals("taken", check("Newnick", "", 5));
            Assertions.assertEquals("Guest #ABCD", log.createGuestName("N1ck", "abcd".repeat(16)));
            Assertions.assertEquals("Guest Ratchet", log.createGuestName("Ratchet", "abcd".repeat(16)));
        }

        @Test
        @DisplayName("A signed removal resets the rename timer and replicates without a staff secret")
        public void testRemoval() {
            submit(START, 1);
            submit(CLAIM_NICK, 2);
            submit(RENAME_NEWNICK, 3);

            Profile before = log.getProfile(root);

            Assertions.assertEquals(3, before.renamed());

            NameRemoval removal = new NameRemoval(before.id(), before.name(), "Name rule");

            Assertions.assertEquals("OK", directory.removeName(removal, 4));
            Assertions.assertEquals("STALE_REVISION", directory.removeName(removal, 5));

            Profile after = log.getProfile(root);

            Assertions.assertEquals(0, after.renamed());
            Assertions.assertTrue(after.name().isEmpty());
            Assertions.assertEquals(before.id(), after.id());
            Assertions.assertEquals(NameStatus.TAKEN, log.getStatus(before.name(), root, 5));
            Assertions.assertEquals(NameStatus.FREE, log.getStatus("Another", root, 5));

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), null)) {
                for (int number = 1; number <= 4; number++) replica.accept(log.getEntry(number));

                Assertions.assertEquals(after, replica.getProfile(root));
                Assertions.assertEquals(NameStatus.TAKEN, replica.getStatus(before.name(), root, 5));
            }
        }
    }

    @Nested
    @DisplayName("Account Tests")
    class AccountTests {

        @Test
        @DisplayName("A signed deletion retains the name for thirty days")
        public void testDeletion() {
            submit(START, 1);
            submit(CLAIM_NICK, 2);

            Assertions.assertEquals("deleted", change(root + ":3:delete:" + device.publicKey() + "::0", device, 3));
            Assertions.assertEquals("taken", check("Nick", "", 2592002));
            Assertions.assertEquals("free", check("Nick", "", 2592003));
            Assertions.assertNull(storage.getAccounts().find("Nick"));
            Assertions.assertThrows(IllegalArgumentException.class, () -> submit(START, 2592004));
        }

        @Test
        @DisplayName("The old password works once and keeps the original stats id")
        public void testLinkPassword() {
            AccountRow old = storage.getAccounts().insert("Nick", BCrypt.withDefaults().hashToString(4, "old password".toCharArray()));

            storage.getSessions().insert("previous", old.id(), Instant.MAX);
            directory = new Directory(storage, hub);
            submit(START, 1);

            Assertions.assertThrows(IllegalArgumentException.class, () -> submit(CLAIM_NICK, 2));

            String request = "apply:" + records.get(CLAIM_NICK_WITH_PASSWORD);

            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request(request, "wrong", 3));

            directory.request(request, "old password", 4);

            Assertions.assertEquals(old.id(), storage.getAccounts().find("Nick").id());
            Assertions.assertNull(storage.getAccounts().find("Nick").passwordHash());
            Assertions.assertNull(storage.getSessions().findAccount("previous", Instant.now()));
            Assertions.assertEquals(old.id(), new Directory(storage, hub).getLog().getProfile(root).id());
            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request(request, "old password", 5));
        }
    }

    @Nested
    @DisplayName("Device Tests")
    class DeviceTests {

        @Test
        @DisplayName("A new device needs approval and paper recovery revokes old devices")
        public void testDevices() throws GeneralSecurityException {
            submit(START, 1);

            TestKeys phone = TestKeys.create();
            String request = TestKeys.sign("openrac-pair-v1:" + phone.publicKey() + ":2", phone);
            String code = directory.request("pair:" + request.substring("openrac-pair-v1:".length()), "", 2);

            Assertions.assertEquals(phone.publicKey(), directory.request("find:" + code, "", 3));

            change(root + ":2:link:" + device.publicKey() + ":" + phone.publicKey() + ":0", device, 3);

            Assertions.assertEquals(root, log.getOwner(phone.publicKey()));

            String path = directory.request("certificate:" + phone.publicKey(), "", 3);
            LoginProof.Proof linked = new LoginProof.Proof(root, phone.publicKey(), "", false, path);

            try (NameLog offline = new NameLog("", Set.of(), null)) {
                Assertions.assertEquals(root, offline.authorize(linked).root());
                Assertions.assertEquals(0, offline.authorize(linked).id());
                Assertions.assertThrows(IllegalArgumentException.class,
                        () -> offline.authorize(new LoginProof.Proof(root, phone.publicKey(), "", false, path + "a")));
            }

            change(root + ":3:revoke:" + phone.publicKey() + ":" + device.publicKey() + ":0", phone, 4);

            Assertions.assertEquals("", log.getOwner(device.publicKey()));

            String reset = root + ":4:recover:" + root + ":" + device.publicKey() + ":0";

            Assertions.assertThrows(IllegalArgumentException.class, () -> change(reset, phone, 5));

            change(reset, TestKeys.fixture(1, root), 5);

            Profile restored = log.getProfile(root);

            Assertions.assertEquals(Set.of(device.publicKey()), restored.devices());
            Assertions.assertEquals(5, restored.recovered());
            Assertions.assertNull(log.authorize(linked));

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), null)) {
                replica.restore(log.createSnapshot(hub, 6));

                Assertions.assertNull(replica.authorize(linked));
                Assertions.assertEquals(log.getCertificate(device.publicKey()), replica.getCertificate(device.publicKey()));
            }
        }
    }
}
