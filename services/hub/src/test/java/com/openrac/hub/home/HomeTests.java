package com.openrac.hub.home;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.model.Admin;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Exercises home ordering, sealed replication and recovery across devices. */

@DisplayName("Home")
class HomeTests {
    private final MemoryAccountStore store = new MemoryAccountStore();
    private Directory directory;
    private ServerKey hub, device, peer, password, next;
    private String root, friend;
    private long now = 100, ticks;
    private static final String PARAMS = ",argon2id,19,65536,3,4," + "ab".repeat(16) + "," + "cd".repeat(24) + "," + "ef".repeat(48);

    @BeforeEach
    void start() throws Exception {
        hub = TestKeys.create();
        next = TestKeys.create();
        password = TestKeys.create();
        directory = new Directory(store, hub, () -> ticks);
        List<String> records = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        for (int i : List.of(0, 1, 10, 11)) directory.request("apply:" + records.get(i), "", now);
        root = Change.read(records.getFirst()).root();
        friend = Change.read(records.get(10)).root();
        device = TestKeys.fixture(11, Change.read(records.getFirst()).value());
        peer = TestKeys.fixture(13, Change.read(records.get(10)).value());
    }

    @Test
    @DisplayName("Social writes share a root across devices and a network across roots")
    void socialLimits() {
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
    void sharedWrites() {
        now += 60;
        request(signed(device, "invite", 1, friend + "," + (now + 1)));
        now += 2;
        Admin.WebRequest invite = new Admin.WebRequest(Admin.WebOp.INVITE, directory.getLog().profile(root).id(),
                directory.getLog().profile(friend).id(), "192.0.2.1", "");
        ticks = 4999;
        Assertions.assertEquals("quota", directory.web(invite, now).result());
        ticks++;
        Assertions.assertEquals("ok", directory.web(invite, now).result());

        // All three verified attempts spent write credits, including the refused send.
        for (int revision = 3; revision <= 29; revision++) request(signed(device, "visible", revision, "1"));
        Assertions.assertEquals("quota", Assertions.assertThrows(IllegalArgumentException.class,
                () -> request(signed(device, "visible", 30, "1"))).getMessage());
        Assertions.assertEquals(29, view(device).revision());
        now += 60;
        request(signed(device, "visible", 30, "1"));
    }

    @Test
    @DisplayName("Lookup aliases share the backup budget and ordinary reads stay open")
    void backupLimits() {
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        for (int i = 0; i < 5; i++) Assertions.assertTrue(request("lookup:" + root).contains(PARAMS));
        Assertions.assertEquals("quota", Assertions.assertThrows(IllegalArgumentException.class, () -> request("lookup:Nick")).getMessage());
        for (int i = 0; i < 35; i++) request("lookup:" + friend);
        now += 60;
        Assertions.assertTrue(request("lookup:Nick").contains(PARAMS));
        for (int i = 2; i <= 31; i++) request(signed(device, "visible", i, "1"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "visible", 32, "1")));
        Assertions.assertEquals(31, view(device).revision());
        IllegalArgumentException receipt = Assertions.assertThrows(IllegalArgumentException.class,
                () -> request(signed(device, "receipt", now, "00")));
        Assertions.assertEquals("quota", receipt.getMessage());
    }

    @Test
    @DisplayName("A full home rolls back both ends and still accepts existing players")
    void homeQuota() {
        ProfileStore homes = new ProfileStore(hub, directory.getLog(), store.homes(), "", Set.of(), Set.of(), 1, true, () -> ticks);
        java.util.function.Consumer<String> send = text -> homes.request(text, now, (a, b) -> Assertions.fail());
        Assertions.assertThrows(IllegalArgumentException.class, () -> send.accept(signed(device, "invite", 1, friend + ",500")));
        send.accept(signed(device, "visible", 1, "1"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> send.accept(signed(peer, "visible", 1, "0")));
        send.accept(signed(device, "profile", 2, "4e69636b;hub.test:7177"));
        String blob = signed(device, "blob", 3, Base64.getEncoder().encodeToString(new byte[2700]));
        Assertions.assertTrue(blob.length() < 4096);
        Assertions.assertThrows(IllegalArgumentException.class, () -> send.accept(blob));
        send.accept(signed(device, "blob", 3, Base64.getEncoder().encodeToString(new byte[120])));
        HomeQuota quota = new HomeQuota(directory.getLog(), 2, true);
        quota.foreign(root);
        Assertions.assertThrows(IllegalArgumentException.class, () -> quota.foreign("12".repeat(32)));
        HomeQuota.profile("a".repeat(4094), "b", "c");
        Assertions.assertThrows(IllegalArgumentException.class, () -> HomeQuota.profile("a".repeat(4094), "bb", "c"));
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

    @Test
    @DisplayName("Legacy pairs wait for both ids and never reappear after removal")
    void testLegacyPairsWaitForBothIdsAndNeverReappearAfterRemoval() {
        NameLog names = directory.getLog();
        long first = names.profile(root).id();
        long second = names.profile(friend).id();
        ProfileStore homes = new ProfileStore(hub, names, store.homes());
        homes.importLegacy(List.of(new com.openrac.hub.accounts.AccountStore.Friendship(first, 999)), now);
        Assertions.assertTrue(view(device).friends().isEmpty());
        List<com.openrac.hub.accounts.AccountStore.Friendship> pairs = List.of(
                new com.openrac.hub.accounts.AccountStore.Friendship(Math.min(first, second), Math.max(first, second)));
        homes.importLegacy(pairs, now);
        directory = new Directory(store, hub, () -> ticks);
        Assertions.assertEquals(friend, view(device).friends().getFirst().root());
        Assertions.assertEquals(root, view(peer).friends().getFirst().root());
        request(signed(peer, "revoke", 2, root));
        new ProfileStore(hub, names, store.homes()).importLegacy(pairs, now);
        directory = new Directory(store, hub, () -> ticks);
        Assertions.assertTrue(view(device).friends().isEmpty());
    }

    @Test
    @DisplayName("A replacement home checks the paper route and both decisions without the old home")
    void testAReplacementHomeChecksThePaperRouteAndBothDecisionsWithoutTheOldHome() throws Exception {
        String invite = signed(device, "invite", 1, friend + ",500");
        request(invite);
        String accept = signed(peer, "accept", 2, view(peer).inbox().getFirst().id());
        request(accept);
        String first = directory.getLog().certificate(device.publicKey());
        String pair = String.join("\n", hub.publicKey(), "100", invite, accept, first, directory.getLog().certificate(peer.publicKey()));
        ServerKey paper = TestKeys.fixture(1, root);
        ServerKey replacement = TestKeys.create();
        String body = String.join("|", "openrac-route-v1", root, "21", replacement.publicKey(), device.publicKey(), "new:77");
        String route = body + "|" + sign(paper, body);
        String publish = "publish:" + first + "~";
        request(publish + route);
        String old = body.replace("|21|", "|20|");
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(publish + old + "|" + sign(paper, old)));
        directory = new Directory(store, hub, () -> ticks);
        Assertions.assertTrue(request(signed(peer, "visit", now, root)).contains(route));
        directory = new Directory(new MemoryAccountStore(), replacement);
        directory.request("apply:" + first, "", now);
        Assertions.assertThrows(IllegalArgumentException.class, () -> request("move:" + route.replace("new:", "other:")));
        request("move:" + route);
        Assertions.assertThrows(IllegalArgumentException.class, () -> request("move:" + route));
        Assertions.assertEquals(21, view(device).revision());
        request(signed(device, "profile", 22, HexFormat.of().formatHex(directory.getLog().profile(root).display()
                .getBytes(StandardCharsets.US_ASCII)) + ";new:77"));
        String bad = Base64.getEncoder().encodeToString(pair.replace(",500", ",501").getBytes(StandardCharsets.US_ASCII));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "pair", 23, bad)));
        request(signed(device, "pair", 23, Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.US_ASCII))));
        Assertions.assertEquals(friend, view(device).friends().getFirst().root());
        Assertions.assertEquals(hub.publicKey(), details(device).carried().get(friend));
        request(signed(device, "visible", 24, "1"));
        view(device);
        Assertions.assertTrue(request(signed(peer, "visit", now, root)).contains("Online"));
        request(signed(device, "block", 25, friend));
        Assertions.assertFalse(request(signed(peer, "visit", now, root)).contains("Online"));
        Assertions.assertTrue(view(device).friends().isEmpty());
    }

    private ProfileStore.Details details(ServerKey author) {
        return ProfileStore.json.fromJson(request(signed(author, "details", now, "ab".repeat(16))), ProfileStore.Details.class);
    }

    @Test
    @DisplayName("Private requests, portable proofs and expiring cards")
    void testPrivateRequestsPortableProofsAndExpiringCards() {
        String invite = signed(device, "invite", 1, friend + ",500");
        request(invite);
        Assertions.assertEquals(friend, details(device).outgoing().getFirst().root());
        String accept = signed(peer, "accept", 2, view(peer).inbox().getFirst().id());
        request(accept);
        Assertions.assertTrue(details(device).outgoing().isEmpty());
        ProfileStore.Pair proof = ProfileStore.json.fromJson(request(signed(peer, "proof", now, root)), ProfileStore.Pair.class);
        Assertions.assertEquals(invite, proof.invite());
        Assertions.assertEquals(accept, proof.accept());
        Assertions.assertEquals(directory.getLog().certificate(device.publicKey()), proof.inviter());
        Assertions.assertEquals(directory.getLog().certificate(peer.publicKey()), proof.recipient());
        request(signed(device, "visible", 3, "1"));
        String pulse = "11".repeat(16) + ",4c6f626279,683a31,1,2,5,";
        request(signed(device, "pulse", now, pulse));
        Assertions.assertEquals("h:1", details(peer).activity().get(root).server());
        Assertions.assertEquals(5, details(peer).activity().get(root).input());
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "pulse", now, pulse + "01")));
        now += 30;
        view(device);
        Assertions.assertEquals("h:1", details(peer).activity().get(root).server());
        now += 90;
        Presence.Activity basic = details(peer).activity().get(root);
        Assertions.assertFalse(basic.joinable());
        Assertions.assertEquals("", basic.server());
        Assertions.assertEquals("Online", basic.text());
        Assertions.assertEquals(130, basic.seen());
        now += 30;
        Assertions.assertEquals("Offline", details(peer).activity().get(root).text());
        request(signed(device, "visible", 4, "0"));
        Assertions.assertEquals(0, details(peer).activity().get(root).seen());
    }

    @Test
    @DisplayName("Unknown keys can be blocked and clan tags survive a join")
    void testUnknownKeysCanBeBlockedAndClanTagsSurviveAJoin() {
        String guest = "be".repeat(32);
        request(signed(device, "block", 1, guest));
        Assertions.assertEquals(guest, view(device).blocks().getFirst().root());
        Assertions.assertTrue(directory.blocked(root, guest));
        Assertions.assertTrue(directory.blocked(guest, root));
        Assertions.assertFalse(directory.blocked(friend, guest));
        request(signed(device, "unblock", 2, guest));
        Assertions.assertFalse(directory.blocked(root, guest));
        request(signed(device, "clan", 3, "Bolts,R3"));
        request(signed(device, "clanInvite", 4, friend + ",600"));
        request(signed(peer, "accept", 2, view(peer).inbox().getFirst().id()));
        Assertions.assertEquals("R3", details(peer).tag());
        request(signed(peer, "kick", 3, friend));
        Assertions.assertEquals("", details(peer).tag());
    }

    @Test
    @DisplayName("Index requests bound page and column numbers before lookup")
    void testIndexRequestsBoundPageAndColumnNumbersBeforeLookup() {
        for (String bad : List.of("3 0 3 1 1 33", "3 0 3 1 0 32", "4 0 100 1 1 1", "1 3 0 0 1 1"))
            Assertions.assertThrows(IllegalArgumentException.class, () -> PlayerIndex.query(bad, null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "receipt", now, "00")));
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
    @DisplayName("Backup is restricted and completion survives replay and snapshot")
    void testBackupIsRestrictedAndCompletionSurvivesReplayAndSnapshot() {
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        Assertions.assertThrows(IllegalArgumentException.class, () -> view(password));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(begin(2) + "0"));
        request(begin(2));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(begin(3)));
        Assertions.assertThrows(IllegalArgumentException.class, () -> view(next));
        directory = new Directory(store, hub, () -> ticks);
        Assertions.assertEquals(now + 259200, directory.getLog().profile(root).waitState().ready());
        now -= 50;
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        now = 259299;
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        now++;
        request(complete(3));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        Assertions.assertThrows(IllegalArgumentException.class, () -> view(device));
        Assertions.assertEquals(3, view(next).revision());
        NameLog log = directory.getLog();
        Assertions.assertEquals(Set.of(next.publicKey()), log.profile(root).devices());
        Assertions.assertFalse(request("lookup:" + root).contains(password.publicKey()));
        try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), null)) {
            replica.restore(log.snapshot(hub, now));
            Assertions.assertEquals(log.profile(root), replica.profile(root));
            Assertions.assertEquals(log.certificate(next.publicKey()), replica.certificate(next.publicKey()));
        }
        Assertions.assertEquals(log.profile(root), new Directory(store, hub).getLog().profile(root));
    }

    @Test
    @DisplayName("Administrative cancellation is ordered, sealed and replayable")
    void testAdministrativeVeto() {
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        request(begin(2));
        long id = directory.getLog().profile(root).id();
        Admin.SocialRequest query = new Admin.SocialRequest(Admin.SocialOp.RECOVERY, id, 0, 0, 0, 1);
        Admin.Recovery wait = directory.administer(query, now).recoveries().getFirst();
        Assertions.assertEquals("WAITING", wait.state());
        Assertions.assertEquals("PASSWORD", wait.method());
        Assertions.assertFalse(wait.toString().contains(password.publicKey()));
        Admin.SocialRequest cancel = new Admin.SocialRequest(Admin.SocialOp.CANCEL_RECOVERY, id, wait.revision(), 0, 0, 1);
        Assertions.assertEquals("OK", directory.administer(cancel, now).result());
        Assertions.assertEquals("STALE_REVISION", directory.administer(cancel, now).result());
        Directory restarted = new Directory(store, hub, () -> ticks);
        Assertions.assertEquals("VETOED", restarted.administer(query, now).recoveries().getFirst().state());
        now += 72 * 3600;
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(complete(4)));
    }

    @Test
    @DisplayName("Clan changes affect every member and stale commands cannot disband")
    void testAdministrativeClan() {
        request(signed(device, "clan", 1, "Bolts"));
        request(signed(device, "clanInvite", 2, friend + ",700"));
        request(signed(peer, "accept", 2, view(peer).inbox().getFirst().id()));
        request(signed(device, "notice", 4, "0,4869"));
        Admin.SocialRequest query = new Admin.SocialRequest(Admin.SocialOp.CLANS, 0, 0, 0, 0, 10);
        Admin.Clan clan = directory.administer(query, now).clans().getFirst();
        Assertions.assertEquals("Hi", clan.notice());
        Assertions.assertFalse(clan.toString().contains(friend));
        long id = clan.id();
        Admin.SocialRequest clear = new Admin.SocialRequest(Admin.SocialOp.CLEAR_NOTICE, id, clan.revision(), 0, 0, 1);
        Assertions.assertEquals("OK", directory.administer(clear, now).result());
        Assertions.assertTrue(view(peer).clan().message().isEmpty());
        Assertions.assertEquals("STALE_REVISION", directory.administer(clear, now).result());
        long member = directory.getLog().profile(friend).id();
        long cleared = directory.administer(query, now).clans().getFirst().revision();
        request(signed(device, "leader", view(device).revision() + 1, friend));
        Admin.SocialRequest stale = new Admin.SocialRequest(Admin.SocialOp.DISBAND, id, cleared, 0, 0, 1);
        Assertions.assertEquals("STALE_REVISION", directory.administer(stale, now).result());
        long transferred = directory.administer(query, now).clans().getFirst().revision();
        Admin.SocialRequest remove = new Admin.SocialRequest(Admin.SocialOp.REMOVE_MEMBER, id, transferred, member, 0, 1);
        Assertions.assertEquals("OK", directory.administer(remove, now).result());
        Assertions.assertNull(view(peer).clan());
        long current = directory.administer(query, now).clans().getFirst().revision();
        Admin.SocialRequest disband = new Admin.SocialRequest(Admin.SocialOp.DISBAND, id, current, 0, 0, 1);
        Assertions.assertEquals("OK", directory.administer(disband, now).result());
        Assertions.assertNull(view(device).clan());
    }

    @Test
    @DisplayName("Veto locks both methods and an old authorization cannot restart it")
    void testVetoLocksBothMethodsAndAnOldAuthorizationCannotRestartIt() throws Exception {
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        String replay = begin(2);
        request(replay);
        String veto = "openrac-id-v1:" + root + ":4:cancel:" + device.publicKey() + "::0";
        Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request("apply:" + TestKeys.sign(veto, password), "", now));
        directory.request("apply:" + TestKeys.sign(veto, device), "", now);
        now += 604799;
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(begin(4)));
        now++;
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(replay));
        request(begin(4));
        ServerKey paper = TestKeys.fixture(1, root);
        String recover = "openrac-id-v1:" + root + ":6:recover:" + root + ":" + peerKey() + ":0";
        directory.request("apply:" + TestKeys.sign(recover, paper), "", now);
        Assertions.assertEquals(now + 604800, directory.getLog().profile(root).waitState().blocked());
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(complete(6)));
    }

    private static String peerKey() throws Exception {
        return TestKeys.create().publicKey();
    }

    @Test
    @DisplayName("Signed pair revocation spam and invisible lease")
    void testSignedPairRevocationSpamAndInvisibleLease() {
        String invite = signed(device, "invite", 1, friend + ",700");
        request(invite);
        now += 6;
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "invite", 2, friend + ",800")));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(peer, "accept", 2, PlayerKeys.hash(invite + "x"))));
        request(signed(peer, "accept", 2, PlayerKeys.hash(invite)));
        Assertions.assertFalse(view(peer).friends().getFirst().online());
        request(signed(device, "visible", 3, "1"));
        view(device);
        Assertions.assertTrue(view(peer).friends().getFirst().online());
        now += 120;
        Assertions.assertFalse(view(peer).friends().getFirst().online());
        view(device);
        request(signed(device, "visible", 4, "0"));
        Assertions.assertFalse(view(peer).friends().getFirst().online());
        ticks += 5000;
        String location = "play.example.org:7770 ABC234";
        String wrongCode = HexFormat.of().formatHex("play.example.org:7770 ABC012".getBytes(StandardCharsets.US_ASCII));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "join", 5, friend + ",230," + wrongCode)));
        String encoded = HexFormat.of().formatHex(location.getBytes(StandardCharsets.US_ASCII));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "join", 5, friend + ",230,6869")));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "join", 5, friend + ",827," + encoded)));
        request(signed(device, "join", 5, friend + ",230," + encoded));
        Assertions.assertEquals(location, view(peer).inbox().getFirst().text());
        now += 10;
        Assertions.assertTrue(view(peer).inbox().isEmpty());
        request(signed(peer, "revoke", 4, root));
        Assertions.assertTrue(view(device).friends().isEmpty());
        request(signed(peer, "block", 5, root));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "invite", 8, friend + ",800")));
        Assertions.assertEquals(1, view(peer).blocks().size());
    }

    @Test
    @DisplayName("Profiles concurrent devices and tombstones")
    void testProfilesConcurrentDevicesAndTombstones() throws Exception {
        ServerKey other = TestKeys.create();
        String pair = TestKeys.sign("openrac-pair-v1:" + other.publicKey() + ":" + now, other);
        String code = directory.request("pair:" + pair.substring(16), "", now);
        Assertions.assertEquals(other.publicKey(), directory.request("find:" + code, "", now));
        String link = "openrac-id-v1:" + root + ":3:link:" + device.publicKey() + ":" + other.publicKey() + ":0";
        directory.request("apply:" + TestKeys.sign(link, device), "", now);
        String profile = signed(device, "profile", 1, "4e69636b;hub.test:7177");
        request(profile);
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(profile));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(other, "profile", 1, "4e69636b;elsewhere:7177")));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "profile", 2, "x".repeat(4096))));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "profile", 2, "4e69636b;a:1,b:1,c:1,d:1")));
        String blob = signed(other, "blob", 2, Base64.getEncoder().encodeToString(new byte[80]));
        request(blob);
        request(signed(device, "clear", 3, ""));
        directory = new Directory(store, hub, () -> ticks);
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(blob));
        Assertions.assertTrue(request(signed(other, "fetch", now, "01".repeat(16))).contains("|clear|3|"));
        Assertions.assertEquals(3, view(device).blob());
    }

    @Test
    @DisplayName("Trusted friends require age and three different current accounts")
    void testTrustedFriendsRequireAgeAndThreeDifferentCurrentAccounts() throws Exception {
        NameLog log = directory.getLog();
        ProfileStore.State state = new ProfileStore.State();
        List<ServerKey> votes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String id = peerKey();
            ServerKey voter = TestKeys.create();
            // Seed the already verified account index, independent of registration work.
            log.append(new Change(id, 1, "start", id, voter.publicKey(), "fixture"), 0, now, hub, (p, e) -> {});
            votes.add(voter);
            state.friends.put(id, new ProfileStore.Pair(now, "invite", "accept"));
        }
        ProfileStore.Command command = new ProfileStore.Command(root, device.publicKey(), "trust", 1, String.join(",", state.friends.keySet()), "");
        now += Recovery.MIN_AGE - 1;
        Assertions.assertThrows(IllegalArgumentException.class, () -> state.recovery.configure(command, state, now));
        now++;
        state.recovery.configure(command, state, now);
        String body = "openrac-recovery-v1|" + root + "|2|1|" + next.publicKey() + "|" + (now + 600) + "|friends";
        List<String> signed = votes.stream().map(v -> v.publicKey() + sign(v, body)).toList();
        String prefix = body + "|" + sign(next, body) + "|";
        for (List<String> bad : List.of(signed.subList(0, 2), Collections.nCopies(3, signed.getFirst()))) {
            String[] f = (prefix + String.join(",", bad)).split("\\|");
            Assertions.assertThrows(IllegalArgumentException.class, () -> state.recovery.verify(f, log.profile(root), state, log, now));
        }
        String[] f = (prefix + String.join(",", signed.subList(0, 3))).split("\\|");
        Assertions.assertEquals(next.publicKey(), state.recovery.verify(f, log.profile(root), state, log, now));
        state.friends.remove(log.owner(votes.getFirst().publicKey()));
        Assertions.assertThrows(IllegalArgumentException.class, () -> state.recovery.verify(f, log.profile(root), state, log, now));
    }

    @Test
    @DisplayName("Three approved friends can replace only after the wait")
    void testThreeApprovedFriendsCanReplaceOnlyAfterTheWait() throws Exception {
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
            ticks += 5000;
        }
        String trustees = String.join(",", voters.stream().map(v -> log.owner(v.publicKey())).toList());
        String trust = signed(device, "trust", 11, trustees);
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(trust));
        now += Recovery.MIN_AGE;
        request(trust);
        String body = "openrac-recovery-v1|" + root + "|2|11|" + next.publicKey() + "|" + (now + 600) + "|friends";
        String approvals = String.join(",", voters.stream().limit(3).map(v -> v.publicKey() + sign(v, body)).toList());
        request(body + "|" + sign(next, body) + "|" + approvals);
        Admin.SocialRequest waits = new Admin.SocialRequest(Admin.SocialOp.RECOVERIES, 0, 0, 0, 0, 10);
        Admin.Recovery wait = directory.administer(waits, now).recoveries().getFirst();
        Assertions.assertEquals(3, wait.approvals());
        Assertions.assertFalse(wait.toString().contains(voters.getFirst().publicKey()));
        long ready = now + 72 * 3600;
        Assertions.assertTrue(directory.request("status:" + root, "", now).endsWith(":" + ready + ":0"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(complete(3)));
        now = ready;
        request(complete(3));
        Assertions.assertEquals(Set.of(next.publicKey()), log.profile(root).devices());
        Assertions.assertTrue(view(next).trusted().isEmpty());
        Assertions.assertEquals(5, view(next).friends().size());
    }

    @Test
    @DisplayName("Clan invitations bulletin leadership and deletion are consistent")
    void testClanInvitationsBulletinLeadershipAndDeletionAreConsistent() {
        request(signed(device, "clan", 1, "Bolts"));
        long id = view(device).clan().id();
        Assertions.assertEquals(request("clan:Bolts"), request("clan:#" + id));
        request(signed(device, "clanInvite", 2, friend + ",700"));
        Assertions.assertEquals(friend, view(device).clan().invited().getFirst().root());
        String stale = view(peer).inbox().getFirst().id();
        request(signed(device, "withdraw", 3, friend));
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(peer, "accept", 3, stale)));
        now += 500;
        ticks = 4999;
        Assertions.assertEquals("quota", Assertions.assertThrows(IllegalArgumentException.class,
                () -> request(signed(device, "clanInvite", 4, friend + ",700"))).getMessage());
        now -= 500;
        ticks++;
        request(signed(device, "clanInvite", 4, friend + ",700"));
        request(signed(peer, "accept", 4, view(peer).inbox().getFirst().id()));
        Assertions.assertTrue(view(device).clan().invited().isEmpty());
        Assertions.assertEquals(2, view(peer).clan().members().size());
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(peer, "notice", 5, "0,4869")));
        request(signed(device, "notice", 6, "0,4869"));
        Assertions.assertEquals("Hi", view(peer).clan().message());
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "notice", 7, "0,41")));
        request(signed(device, "leader", 7, friend));
        Assertions.assertEquals(friend, view(peer).clan().leader());
        String deletion = "openrac-id-v1:" + friend + ":3:delete:" + peer.publicKey() + "::0";
        directory.request("apply:" + TestKeys.sign(deletion, peer), "", now);
        Assertions.assertEquals(root, view(device).clan().leader());
        Assertions.assertEquals(1, view(device).clan().members().size());
        request(signed(device, "disband", 9, ""));
        Assertions.assertNull(view(device).clan());
    }

    @Test
    @DisplayName("Only the challenged leader may accept and disband removes both copies")
    void testOnlyTheChallengedLeaderMayAcceptAndDisbandRemovesBothCopies() {
        request(signed(device, "clan", 1, "Bolts"));
        request(signed(peer, "clan", 1, "Rockets"));
        String opponent = String.valueOf(view(peer).clan().id());
        request(signed(device, "challenge", 2, opponent));
        ProfileStore.Match sent = view(device).clan().matches().getFirst();
        Assertions.assertEquals("Rockets", sent.opponent().name());
        Assertions.assertFalse(sent.request().accepted());
        String ticket = String.valueOf(sent.request().id());
        Assertions.assertThrows(IllegalArgumentException.class, () -> request(signed(device, "agree", 3, ticket)));
        request(signed(peer, "agree", 3, ticket));
        Assertions.assertTrue(view(device).clan().matches().getFirst().request().accepted());
        request(signed(device, "cancelMatch", 4, ticket));
        Assertions.assertTrue(view(peer).clan().matches().isEmpty());
        ticks += 5000;
        request(signed(device, "challenge", 5, opponent));
        request(signed(peer, "disband", 6, ""));
        Assertions.assertTrue(view(device).clan().matches().isEmpty());
    }

    @Test
    @DisplayName("Full inbox reuses expired slots only")
    void testFullInboxReusesExpiredSlotsOnly() {
        Inbox inbox = new Inbox();
        for (int i = 0; i < Inbox.LIMIT; i++)
            inbox.send(new ProfileStore.Command("peer" + i, "", "invite", 1, "", "signed" + i), "", now, now + 60);
        ProfileStore.Command extra = new ProfileStore.Command("extra", "", "invite", 1, "", "one more");
        Assertions.assertThrows(IllegalArgumentException.class, () -> inbox.send(extra, "", now, now + 60));
        Assertions.assertThrows(IllegalArgumentException.class, () -> inbox.take(PlayerKeys.hash("signed0"), now + 60));
        inbox.send(extra, "", now + 60, now + 61);
        Assertions.assertEquals(1, inbox.items.size());
    }

    @Test
    @DisplayName("Failed mirror catches up with veto migration and deletion")
    void testFailedMirrorCatchesUpWithVetoMigrationAndDeletion() throws Exception {
        HomeStorage storage = new HomeStorage(null);
        Map<String, String> mirror = new HashMap<String, String>();
        storage.load(TestKeys.create(), mirror::put);
        Set<String> authority = Set.of(hub.publicKey());
        ProfileStore.State state = new ProfileStore.State();
        state.homes = List.of("primary:1", "other:2");
        state.revision = 1;
        request(signed(device, "backup", 1, password.publicKey() + PARAMS));
        request(begin(2));
        Profile pending = directory.getLog().profile(root);
        String copy = Replication.export(hub, pending, state, "other:2").record();
        Replication.receive(copy, authority, "other:2", mirror, storage);
        Assertions.assertEquals(now + 259200, Replication.read(copy).ready());
        String veto = "openrac-id-v1:" + root + ":4:cancel:" + device.publicKey() + "::0";
        directory.request("apply:" + TestKeys.sign(veto, device), "", now);
        Profile after = directory.getLog().profile(root);
        String conflict = Replication.export(hub, after, state, "other:2").record();
        Assertions.assertThrows(IllegalArgumentException.class, () -> Replication.receive(conflict, authority, "other:2", mirror, storage));
        state.revision = 3;
        String update = Replication.export(hub, after, state, "other:2").record();
        Replication.receive(update, authority, "other:2", mirror, storage);
        Assertions.assertEquals(now + 604800, Replication.read(update).blocked());
        Assertions.assertThrows(IllegalArgumentException.class, () -> Replication.receive(copy, authority, "other:2", mirror, storage));
        state.revision++;
        state.homes = List.of("primary:1", "replacement:3");
        String removal = Replication.export(hub, after, state, "other:2").record();
        Replication.receive(removal, authority, "other:2", mirror, storage);
        Assertions.assertTrue(Replication.read(removal).removed());
        String deletion = "openrac-id-v1:" + root + ":5:delete:" + device.publicKey() + "::0";
        directory.request("apply:" + TestKeys.sign(deletion, device), "", now);
        Assertions.assertTrue(Replication.read(Replication.export(hub, directory.getLog().profile(root), state, "replacement:3").record()).removed());
        Assertions.assertThrows(IllegalArgumentException.class, () -> view(device));
    }
}
