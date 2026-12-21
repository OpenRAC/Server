package com.openrac.hub.home;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class HomeTests {
    private final MemoryAccountStore store = new MemoryAccountStore();
    private Directory directory;
    private ServerKey hub, device, peer, password, next;
    private String root, friend;
    private long now = 100;
    private static final String PARAMS = ",argon2id,19,65536,3,4," + "ab".repeat(16) + "," + "cd".repeat(24) + "," + "ef".repeat(48);

    @BeforeEach
    void start() throws Exception {
        hub = TestKeys.create();
        next = TestKeys.create();
        password = TestKeys.create();
        directory = new Directory(store, hub);
        var records = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        for (int i : List.of(0, 1, 10, 11)) directory.request("apply:" + records.get(i), "", now);
        root = Change.read(records.getFirst()).root();
        friend = Change.read(records.get(10)).root();
        device = TestKeys.fixture(11, Change.read(records.getFirst()).value());
        peer = TestKeys.fixture(13, Change.read(records.get(10)).value());
    }

    private static String sign(ServerKey author, String text) {
        return author.sign(text.getBytes(StandardCharsets.UTF_8));
    }

    private String signed(ServerKey author, String action, long version, String value) {
        String body = "openrac-social-v1|" + (author == peer ? friend : root) + "|" + author.publicKey() + "|" + action + "|" + version + "|" + value;
        return body + "|" + sign(author, body);
    }

    private String request(String text) {
        return directory.request("home:" + text, "", now);
    }

    private ProfileStore.View view(ServerKey author) {
        return ProfileStore.json.fromJson(request(signed(author, "poll", now, "ab".repeat(16))), ProfileStore.View.class);
    }

    private String begin(long version) {
        String body = "openrac-recovery-v1|" + root + "|" + version + "|1|" + next.publicKey() + "|" + (now + 600) + "|password";
        return body + "|" + sign(next, body) + "|" + sign(password, body);
    }

    private String complete(long version) {
        String body = "openrac-finish-v1|" + root + "|" + version + "|" + next.publicKey();
        return body + "|" + sign(next, body);
    }

    @Test
    void backupIsRestrictedAndCompletionSurvivesReplayAndSnapshot() {
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        assertThrows(IllegalArgumentException.class, () -> view(password));
        assertThrows(IllegalArgumentException.class, () -> request(begin(2) + "0"));
        request(begin(2));
        assertThrows(IllegalArgumentException.class, () -> request(begin(3)));
        assertThrows(IllegalArgumentException.class, () -> view(next));
        directory = new Directory(store, hub);
        assertEquals(now + 259200, directory.getLog().profile(root).waitState().ready());
        now -= 50;
        assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        now = 259299;
        assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        now++;
        request(complete(3));
        assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        assertThrows(IllegalArgumentException.class, () -> view(device));
        assertEquals(3, view(next).revision());
        NameLog log = directory.getLog();
        assertEquals(Set.of(next.publicKey()), log.profile(root).devices());
        assertFalse(request("lookup:" + root).contains(password.publicKey()));
        try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), null)) {
            replica.restore(log.snapshot(hub, now));
            assertEquals(log.profile(root), replica.profile(root));
            assertEquals(log.certificate(next.publicKey()), replica.certificate(next.publicKey()));
        }
        assertEquals(log.profile(root), new Directory(store, hub).getLog().profile(root));
    }

    @Test
    void vetoLocksBothMethodsAndAnOldAuthorizationCannotRestartIt() throws Exception {
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        String replay = begin(2);
        request(replay);
        String veto = "openrac-id-v1:" + root + ":4:cancel:" + device.publicKey() + "::0";
        assertThrows(IllegalArgumentException.class, () -> directory.request("apply:" + TestKeys.sign(veto, password), "", now));
        directory.request("apply:" + TestKeys.sign(veto, device), "", now);
        now += 604799;
        assertThrows(IllegalArgumentException.class, () -> request(begin(4)));
        now++;
        assertThrows(IllegalArgumentException.class, () -> request(replay));
        request(begin(4));
        ServerKey paper = TestKeys.fixture(1, root);
        String recover = "openrac-id-v1:" + root + ":6:recover:" + root + ":" + peerKey() + ":0";
        directory.request("apply:" + TestKeys.sign(recover, paper), "", now);
        assertEquals(now + 604800, directory.getLog().profile(root).waitState().blocked());
        assertThrows(IllegalArgumentException.class, () -> request(complete(6)));
    }

    private static String peerKey() throws Exception {
        return TestKeys.create().publicKey();
    }

    @Test
    void signedPairRevocationSpamAndInvisibleLease() {
        String invite = signed(device, "invite", 1, friend + ",700");
        request(invite);
        now += 6;
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "invite", 2, friend + ",800")));
        assertThrows(IllegalArgumentException.class, () -> request(signed(peer, "accept", 2, PlayerKeys.hash(invite + "x"))));
        request(signed(peer, "accept", 2, PlayerKeys.hash(invite)));
        assertFalse(view(peer).friends().getFirst().online());
        request(signed(device, "visible", 3, "1"));
        view(device);
        assertTrue(view(peer).friends().getFirst().online());
        now += 120;
        assertFalse(view(peer).friends().getFirst().online());
        view(device);
        request(signed(device, "visible", 4, "0"));
        assertFalse(view(peer).friends().getFirst().online());
        String location = "play.example.org:7770 ABC234";
        String wrongCode = HexFormat.of().formatHex("play.example.org:7770 ABC012".getBytes(StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "join", 5, friend + ",230," + wrongCode)));
        String encoded = HexFormat.of().formatHex(location.getBytes(StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "join", 5, friend + ",230,6869")));
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "join", 5, friend + ",827," + encoded)));
        request(signed(device, "join", 5, friend + ",230," + encoded));
        assertEquals(location, view(peer).inbox().getFirst().text());
        now += 10;
        assertTrue(view(peer).inbox().isEmpty());
        request(signed(peer, "revoke", 4, root));
        assertTrue(view(device).friends().isEmpty());
        request(signed(peer, "block", 5, root));
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "invite", 8, friend + ",800")));
        assertEquals(1, view(peer).blocks().size());
    }

    @Test
    void profilesConcurrentDevicesAndTombstones() throws Exception {
        ServerKey other = TestKeys.create();
        String pair = TestKeys.sign("openrac-pair-v1:" + other.publicKey() + ":" + now, other);
        String code = directory.request("pair:" + pair.substring(16), "", now);
        assertEquals(other.publicKey(), directory.request("find:" + code, "", now));
        String link = "openrac-id-v1:" + root + ":3:link:" + device.publicKey() + ":" + other.publicKey() + ":0";
        directory.request("apply:" + TestKeys.sign(link, device), "", now);
        String profile = signed(device, "profile", 1, "4e69636b;hub.test:7177");
        request(profile);
        assertThrows(IllegalArgumentException.class, () -> request(profile));
        assertThrows(IllegalArgumentException.class, () -> request(signed(other, "profile", 1, "4e69636b;elsewhere:7177")));
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "profile", 2, "x".repeat(4096))));
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "profile", 2, "4e69636b;a:1,b:1,c:1,d:1")));
        String blob = signed(other, "blob", 2, Base64.getEncoder().encodeToString(new byte[80]));
        request(blob);
        request(signed(device, "clear", 3, ""));
        directory = new Directory(store, hub);
        assertThrows(IllegalArgumentException.class, () -> request(blob));
        assertTrue(request(signed(other, "fetch", now, "01".repeat(16))).contains("|clear|3|"));
        assertEquals(3, view(device).blob());
    }

    @Test
    void trustedFriendsRequireAgeAndThreeDifferentCurrentAccounts() throws Exception {
        NameLog log = directory.getLog();
        var state = new ProfileStore.State();
        List<ServerKey> votes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String id = peerKey();
            ServerKey voter = TestKeys.create();
            // Seed the already verified account index, independent of registration work.
            log.append(new Change(id, 1, "start", id, voter.publicKey(), "fixture"), 0, now, hub, (p, e) -> {});
            votes.add(voter);
            state.friends.put(id, new ProfileStore.Pair(now, "invite", "accept"));
        }
        var command = new ProfileStore.Command(root, device.publicKey(), "trust", 1, String.join(",", state.friends.keySet()), "");
        now += Recovery.MIN_AGE - 1;
        assertThrows(IllegalArgumentException.class, () -> state.recovery.configure(command, state, now));
        now++;
        state.recovery.configure(command, state, now);
        String body = "openrac-recovery-v1|" + root + "|2|1|" + next.publicKey() + "|" + (now + 600) + "|friends";
        List<String> signed = votes.stream().map(v -> v.publicKey() + sign(v, body)).toList();
        String prefix = body + "|" + sign(next, body) + "|";
        for (var bad : List.of(signed.subList(0, 2), Collections.nCopies(3, signed.getFirst()))) {
            String[] f = (prefix + String.join(",", bad)).split("\\|");
            assertThrows(IllegalArgumentException.class, () -> state.recovery.verify(f, log.profile(root), state, log, now));
        }
        String[] f = (prefix + String.join(",", signed.subList(0, 3))).split("\\|");
        assertEquals(next.publicKey(), state.recovery.verify(f, log.profile(root), state, log, now));
        state.friends.remove(log.owner(votes.getFirst().publicKey()));
        assertThrows(IllegalArgumentException.class, () -> state.recovery.verify(f, log.profile(root), state, log, now));
    }

    @Test
    void threeApprovedFriendsCanReplaceOnlyAfterTheWait() throws Exception {
        NameLog log = directory.getLog();
        List<ServerKey> voters = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String trustee = peerKey();
            ServerKey voter = TestKeys.create();
            log.append(new Change(trustee, 1, "start", trustee, voter.publicKey(), "fixture"), 0, now, hub, (p, e) -> {});
            voters.add(voter);
            String invite = signed(device, "invite", 2 * i + 1, trustee + "," + (now + 100));
            request(invite);
            String accept = "openrac-social-v1|" + trustee + "|" + voter.publicKey() + "|accept|2|" + PlayerKeys.hash(invite);
            request(accept + "|" + sign(voter, accept));
            now += 5;
        }
        String trustees = String.join(",", voters.stream().map(v -> log.owner(v.publicKey())).toList());
        String trust = signed(device, "trust", 11, trustees);
        assertThrows(IllegalArgumentException.class, () -> request(trust));
        now += Recovery.MIN_AGE;
        request(trust);
        String body = "openrac-recovery-v1|" + root + "|2|11|" + next.publicKey() + "|" + (now + 600) + "|friends";
        String approvals = String.join(",", voters.stream().limit(3).map(v -> v.publicKey() + sign(v, body)).toList());
        request(body + "|" + sign(next, body) + "|" + approvals);
        long ready = now + 72 * 3600;
        assertTrue(directory.request("status:" + root, "", now).endsWith(":" + ready + ":0"));
        assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        now = ready;
        request(complete(3));
        assertEquals(Set.of(next.publicKey()), log.profile(root).devices());
        assertTrue(view(next).trusted().isEmpty());
        assertEquals(5, view(next).friends().size());
    }

    @Test
    void clanInvitationsBulletinLeadershipAndDeletionAreConsistent() {
        request(signed(device, "clan", 1, "Bolts"));
        long id = view(device).clan().id();
        assertEquals(request("clan:Bolts"), request("clan:#" + id));
        request(signed(device, "clanInvite", 2, friend + ",700"));
        assertEquals(friend, view(device).clan().invited().getFirst().root());
        String stale = view(peer).inbox().getFirst().id();
        request(signed(device, "withdraw", 3, friend));
        assertThrows(IllegalArgumentException.class, () -> request(signed(peer, "accept", 3, stale)));
        now += 5;
        request(signed(device, "clanInvite", 4, friend + ",700"));
        request(signed(peer, "accept", 4, view(peer).inbox().getFirst().id()));
        assertTrue(view(device).clan().invited().isEmpty());
        assertEquals(2, view(peer).clan().members().size());
        assertThrows(IllegalArgumentException.class, () -> request(signed(peer, "notice", 5, "0,4869")));
        request(signed(device, "notice", 6, "0,4869"));
        assertEquals("Hi", view(peer).clan().message());
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "notice", 7, "0,41")));
        request(signed(device, "leader", 7, friend));
        assertEquals(friend, view(peer).clan().leader());
        String deletion = "openrac-id-v1:" + friend + ":3:delete:" + peer.publicKey() + "::0";
        directory.request("apply:" + TestKeys.sign(deletion, peer), "", now);
        assertEquals(root, view(device).clan().leader());
        assertEquals(1, view(device).clan().members().size());
        request(signed(device, "disband", 9, ""));
        assertNull(view(device).clan());
    }

    @Test
    void onlyTheChallengedLeaderMayAcceptAndDisbandRemovesBothCopies() {
        request(signed(device, "clan", 1, "Bolts"));
        request(signed(peer, "clan", 1, "Rockets"));
        String opponent = String.valueOf(view(peer).clan().id());
        request(signed(device, "challenge", 2, opponent));
        var sent = view(device).clan().matches().getFirst();
        assertEquals("Rockets", sent.opponent().name());
        assertFalse(sent.request().accepted());
        String ticket = String.valueOf(sent.request().id());
        assertThrows(IllegalArgumentException.class, () -> request(signed(device, "agree", 3, ticket)));
        request(signed(peer, "agree", 3, ticket));
        assertTrue(view(device).clan().matches().getFirst().request().accepted());
        request(signed(device, "cancelMatch", 4, ticket));
        assertTrue(view(peer).clan().matches().isEmpty());
        now += 5;
        request(signed(device, "challenge", 5, opponent));
        request(signed(peer, "disband", 6, ""));
        assertTrue(view(device).clan().matches().isEmpty());
    }

    @Test
    void fullInboxReusesExpiredSlotsOnly() {
        Inbox inbox = new Inbox();
        for (int i = 0; i < Inbox.LIMIT; i++) {
            inbox.send(new ProfileStore.Command("peer" + i, "", "invite", 1, "", "signed" + i), "", now, now + 60);
        }
        var extra = new ProfileStore.Command("extra", "", "invite", 1, "", "one more");
        assertThrows(IllegalArgumentException.class, () -> inbox.send(extra, "", now, now + 60));
        assertThrows(IllegalArgumentException.class, () -> inbox.take(PlayerKeys.hash("signed0"), now + 60));
        inbox.send(extra, "", now + 60, now + 61);
        assertEquals(1, inbox.items.size());
    }

    @Test
    void failedMirrorCatchesUpWithVetoMigrationAndDeletion() throws Exception {
        var storage = new HomeStorage(null);
        var mirror = new HashMap<String, String>();
        storage.load(TestKeys.create(), mirror::put);
        var authority = Set.of(hub.publicKey());
        var state = new ProfileStore.State();
        state.homes = List.of("primary:1", "other:2");
        state.revision = 1;
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        request(begin(2));
        Profile pending = directory.getLog().profile(root);
        String copy = Replication.export(hub, pending, state, "other:2").record();
        Replication.receive(copy, authority, "other:2", mirror, storage);
        assertEquals(now + 259200, Replication.read(copy).ready());
        String veto = "openrac-id-v1:" + root + ":4:cancel:" + device.publicKey() + "::0";
        directory.request("apply:" + TestKeys.sign(veto, device), "", now);
        Profile after = directory.getLog().profile(root);
        String conflict = Replication.export(hub, after, state, "other:2").record();
        assertThrows(IllegalArgumentException.class, () -> Replication.receive(conflict, authority, "other:2", mirror, storage));
        state.revision = 3;
        String update = Replication.export(hub, after, state, "other:2").record();
        Replication.receive(update, authority, "other:2", mirror, storage);
        assertEquals(now + 604800, Replication.read(update).blocked());
        assertThrows(IllegalArgumentException.class, () -> Replication.receive(copy, authority, "other:2", mirror, storage));
        state.revision++;
        state.homes = List.of("primary:1", "replacement:3");
        String removal = Replication.export(hub, after, state, "other:2").record();
        Replication.receive(removal, authority, "other:2", mirror, storage);
        assertTrue(Replication.read(removal).removed());
        String deletion = "openrac-id-v1:" + root + ":5:delete:" + device.publicKey() + "::0";
        directory.request("apply:" + TestKeys.sign(deletion, device), "", now);
        assertTrue(Replication.read(Replication.export(hub, directory.getLog().profile(root), state, "replacement:3").record()).removed());
        assertThrows(IllegalArgumentException.class, () -> view(device));
    }
}
