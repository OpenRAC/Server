package com.openrac.hub;

import at.favre.lib.crypto.bcrypt.BCrypt;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.accounts.identity.NameArchive;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.accounts.identity.RecoveryWait;
import com.openrac.identity.Login;
import com.openrac.identity.ServerKey;

import java.io.IOException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Rust-generated public work and signatures are checked by the JDK.
 */

@DisplayName("Player identity")
class IdentityTests {
    private final MemoryAccountStore store = new MemoryAccountStore();
    private TestKeys hub;
    private Directory directory;
    private NameLog log;
    private List<String> records;
    private String root;
    private ServerKey device;

    /**
     * Loads deterministic public fixtures from three launcher accounts.
     */

    @BeforeEach
    void setup() throws IOException, GeneralSecurityException {
        records = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines().toList();
        hub = TestKeys.create();
        directory = new Directory(store, hub);
        log = directory.getLog();
        Change start = Change.read(records.getFirst());

        root = start.root();
        device = TestKeys.fixture(11, start.value());
    }

    /**
     * @param index Public fixture number.
     * @param time Ordering second.
     * @return Public result.
     */

    private String submit(int index, long time) {
        return directory.request("apply:" + records.get(index), "", time);
    }

    @Nested
    @DisplayName("Claims and migration")
    class ClaimTests {
        @Test
        @DisplayName("First owner wins, including lookalikes and retained names")
        void testConflict() {
            submit(0, 1);
            submit(1, 2);
            submit(5, 3);
            Assertions.assertEquals("taken", directory.check("NICK", "", 4));
            Assertions.assertEquals("close", directory.check("N1ck", "", 4));
            Assertions.assertThrows(IllegalArgumentException.class, () -> submit(6, 4));
            submit(3, 5);
            Assertions.assertEquals("free", directory.check("Nick", root, 6));
            Assertions.assertEquals("taken", directory.check("Nick", "", 6));
            Assertions.assertEquals("free", directory.check("Nick", "", 2592005));
            submit(4, 2592005);
            Assertions.assertEquals("Nick", log.profile(root).name());
        }

        @Test
        @DisplayName("The previous owner may undo a rename during the hold")
        void testUndo() {
            submit(0, 1);
            submit(1, 2);
            submit(3, 3);
            Assertions.assertEquals("free", directory.request("check:4e69636b:" + root, "", 4));
            submit(4, 4);
            Assertions.assertEquals("Nick", log.profile(root).name());
            Assertions.assertEquals("", log.profile(root).previous());
            Assertions.assertEquals(3, log.profile(root).renamed());
            Assertions.assertEquals("taken", directory.check("Newnick", "", 5));
            Assertions.assertEquals("Guest #ABCD", log.guest("N1ck", "abcd".repeat(16)));
            Assertions.assertEquals("Guest Ratchet", log.guest("Ratchet", "abcd".repeat(16)));
        }

        @Test
        @DisplayName("A signed removal resets the rename timer and replicates without a staff secret")
        void forcedName() {
            submit(0, 1);
            submit(1, 2);
            submit(3, 3);
            Profile before = log.profile(root);
            Assertions.assertEquals(3, before.renamed());
            com.openrac.net.packets.model.Admin.RemoveName removal =
                    new com.openrac.net.packets.model.Admin.RemoveName(before.id(), before.name(), "Name rule");
            Assertions.assertEquals("OK", directory.removeName(removal, 4));
            Assertions.assertEquals("STALE_REVISION", directory.removeName(removal, 5));
            Profile after = log.profile(root);
            Assertions.assertEquals(0, after.renamed());
            Assertions.assertTrue(after.name().isEmpty());
            Assertions.assertEquals(before.id(), after.id());
            Assertions.assertEquals("taken", log.check(before.name(), root, 5));
            Assertions.assertEquals("free", log.check("Another", root, 5));
            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), null)) {
                for (int n = 1; n <= 4; n++) replica.accept(log.entry(n));
                Assertions.assertEquals(after, replica.profile(root));
                Assertions.assertEquals("taken", replica.check(before.name(), root, 5));
            }
        }

        @Test
        @DisplayName("A signed deletion retains the name for thirty days")
        void testDeletion() {
            submit(0, 1);
            submit(1, 2);
            String deletion = "openrac-id-v1:" + root + ":3:delete:" + device.publicKey() + "::0";

            Assertions.assertEquals("deleted", directory.request("apply:" + TestKeys.sign(deletion, device), "", 3));
            Assertions.assertEquals("taken", directory.check("Nick", "", 2592002));
            Assertions.assertEquals("free", directory.check("Nick", "", 2592003));
            Assertions.assertNull(store.find("Nick"));
            Assertions.assertThrows(IllegalArgumentException.class, () -> submit(0, 2592004));
        }

        @Test
        @DisplayName("The old password works once and keeps the original stats id")
        void testLinkPassword() {
            Account old = store.create("Nick", BCrypt.withDefaults().hashToString(4, "old password".toCharArray()));

            store.addSession("previous", old.id(), Instant.MAX);
            directory = new Directory(store, hub);
            submit(0, 1);
            Assertions.assertThrows(IllegalArgumentException.class, () -> submit(1, 2));
            String request = "apply:" + records.get(2);

            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request(request, "wrong", 3));
            directory.request(request, "old password", 4);
            Assertions.assertEquals(old.id(), store.find("Nick").id());
            Assertions.assertNull(store.find("Nick").passwordHash());
            Assertions.assertNull(store.findSession("previous", Instant.now()));
            Assertions.assertEquals(old.id(), new Directory(store, hub).getLog().profile(root).id());
            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request(request, "old password", 5));
        }

        @Test
        @DisplayName("The hourly copy checks monthly files before publication")
        void testArchive(@TempDir Path folder) throws IOException {
            submit(0, 1);
            NameArchive.write(log, hub, folder, Instant.ofEpochSecond(2));
            submit(1, 3);
            submit(3, 3000000);
            NameArchive.write(log, hub, folder, Instant.ofEpochSecond(3000001));
            String[] args = {folder.toString(), hub.publicKey()};

            NameArchive.main(args);
            MemoryAccountStore empty = new MemoryAccountStore();
            Directory replacement = new Directory(empty, hub);

            replacement.restore(folder);
            Assertions.assertEquals(log.hash(), replacement.getLog().hash());
            Assertions.assertEquals(log.profile(root), new Directory(empty, hub).getLog().profile(root));
            Assertions.assertEquals(log.profile(root).id() + 1, empty.allocate());
            Assertions.assertThrows(IllegalArgumentException.class, () -> replacement.restore(folder));
            java.nio.file.Files.writeString(folder.resolve("1970-01.log"), log.entry(2));
            Assertions.assertThrows(IllegalArgumentException.class, () -> NameArchive.main(args));
            MemoryAccountStore untouched = new MemoryAccountStore();

            Assertions.assertThrows(IllegalArgumentException.class, () -> new Directory(untouched, hub).restore(folder));
            Assertions.assertTrue(untouched.history().isEmpty());
        }

        @Test
        @DisplayName("Replicas check ordering, signatures, snapshots and persisted state")
        void testLog(@TempDir Path dir) {
            submit(0, 1);
            submit(1, 2);
            List<String> snapshot = log.snapshot(hub, 2);

            submit(3, 3);
            Path file = dir.resolve("index");

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), file)) {
                Assertions.assertThrows(IllegalArgumentException.class, () -> replica.accept(log.entry(2)));
                Assertions.assertThrows(IllegalArgumentException.class, () -> replica.accept(log.entry(1) + "0"));
                List<String> altered = new ArrayList<>(snapshot);

                altered.set(0, altered.getFirst().replace("Nick", "N1ck"));
                Assertions.assertThrows(IllegalArgumentException.class, () -> replica.restore(altered));
                replica.restore(snapshot);
                replica.accept(log.entry(3));
                Assertions.assertEquals(log.hash(), replica.hash());
            }

            try (NameLog reopened = new NameLog(hub.publicKey(), Set.of(), file)) {
                Assertions.assertEquals(log.profile(root), reopened.profile(root));
                Assertions.assertEquals("taken", reopened.check("Nick", "", 4));
            }
        }
    }

    @Nested
    @DisplayName("Recovery")
    class RecoveryTests {
        @Test
        @DisplayName("A new device needs approval and paper recovery revokes old devices")
        void testDevices() throws GeneralSecurityException {
            submit(0, 1);
            TestKeys phone = TestKeys.create();
            String request = TestKeys.sign("openrac-pair-v1:" + phone.publicKey() + ":2", phone);
            String code = directory.request("pair:" + request.substring("openrac-pair-v1:".length()), "", 2);

            Assertions.assertEquals(phone.publicKey(), directory.request("find:" + code, "", 3));
            String prefix = "openrac-id-v1:" + root;
            String link = prefix + ":2:link:" + device.publicKey() + ":" + phone.publicKey() + ":0";

            directory.request("apply:" + TestKeys.sign(link, device), "", 3);
            Assertions.assertEquals(root, log.owner(phone.publicKey()));
            String path = directory.request("certificate:" + phone.publicKey(), "", 3);
            Login.Proof linked = new Login.Proof(root, phone.publicKey(), "", false, path);

            try (NameLog offline = new NameLog("", Set.of(), null)) {
                Assertions.assertEquals(root, offline.authorize(linked).root());
                Assertions.assertEquals(0, offline.authorize(linked).id());
                Assertions.assertThrows(IllegalArgumentException.class, () -> offline.authorize(new Login.Proof(root, phone.publicKey(), "", false, path + "a")));
            }
            String revoke = prefix + ":3:revoke:" + phone.publicKey() + ":" + device.publicKey() + ":0";

            directory.request("apply:" + TestKeys.sign(revoke, phone), "", 4);
            Assertions.assertEquals("", log.owner(device.publicKey()));
            String reset = prefix + ":4:recover:" + root + ":" + device.publicKey() + ":0";

            Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request("apply:" + TestKeys.sign(reset, phone), "", 5));
            directory.request("apply:" + TestKeys.sign(reset, TestKeys.fixture(1, root)), "", 5);
            Profile restored = log.profile(root);

            Assertions.assertEquals(Set.of(device.publicKey()), restored.devices());
            Assertions.assertEquals(5, restored.recovered());
            Assertions.assertNull(log.authorize(linked));

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), null)) {
                replica.restore(log.snapshot(hub, 6));
                Assertions.assertNull(replica.authorize(linked));
                Assertions.assertEquals(log.certificate(device.publicKey()), replica.certificate(device.publicKey()));
            }
        }

        @Test
        @DisplayName("Only one weak recovery runs, waiting 72 hours with a seven day veto")
        void testWaitAndCancel() {
            RecoveryWait request = RecoveryWait.empty.begin("next", 0);

            Assertions.assertThrows(IllegalArgumentException.class, () -> request.begin("another", 1));
            Assertions.assertThrows(IllegalArgumentException.class, () -> request.finish(259199));
            Assertions.assertEquals("next", request.finish(259200));
            RecoveryWait veto = request.cancel(1);

            Assertions.assertThrows(IllegalArgumentException.class, () -> veto.finish(259200));
            Assertions.assertThrows(IllegalArgumentException.class, () -> veto.begin("later", 604800));
            Assertions.assertEquals("later", veto.begin("later", 604801).candidate());
        }
    }
}
