package com.openrac.api;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.hub.admin.AdminController;
import com.openrac.hub.admin.Policies;
import com.openrac.hub.moderation.banlist.BanList;
import com.openrac.hub.moderation.banlist.Eligibility;
import com.openrac.hub.moderation.banlist.ListFetcher;
import com.openrac.hub.moderation.banlist.SubscriptionStore;
import com.openrac.hub.servers.GameServer;
import com.openrac.hub.servers.ServerController;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.AdminPacket;
import com.openrac.system.Environment;
import com.openrac.utils.Clock;

import java.security.KeyPairGenerator;
import java.util.List;

/** Follow the signed cache through the hub's actual policy and public directory packets. */

@DisplayName("Official hub publication")
class BanListPublicationTests {
    private final EmbeddedChannel channel = new EmbeddedChannel();
    private final EmbeddedChannel watcher = new EmbeddedChannel();
    private final EmbeddedChannel legacy = new EmbeddedChannel();
    private final long now = System.currentTimeMillis();
    private final Storage storage = new Storage("", "", "");
    private final SubscriptionStore store = new SubscriptionStore(storage.sql);
    private ServerKey signer;
    private GameServer optedIn;
    private GameServer other;

    @BeforeEach
    void configure() throws Exception {
        signer = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
        Environment.load(new String[]{"--official-hub", "true", "--ban-list-authorities", "league=" + signer.publicKey(),
                "--official-deletion-policies", ":7770=https://league.example/delete"});
        ServerController.watch(watcher);
        optedIn = ServerController.add(channel, "CA", "Region", "", 7770, 0, Clock.now());
        optedIn.negotiate("1", Admin.TELEMETRY_V1 | Admin.ACTIONS, false);
        other = ServerController.add(legacy, "US", "Legacy", "", 7771, 1, Clock.now());
        other.negotiate("1", Admin.TELEMETRY_V1, true);
        store.add("league", "https://lists.example/league", signer.publicKey());
    }

    @AfterEach
    void close() {
        ServerController.remove(optedIn);
        ServerController.remove(other);
        channel.finishAndReleaseAll();
        legacy.finishAndReleaseAll();
        watcher.finishAndReleaseAll();
        AdminController.install(new Admin.Command(0, Admin.Action.POLICY, 0, "", 0, "", Admin.Policy.open));
        storage.close();
        Environment.load(new String[]{"--official-hub", "false", "--ban-list-authorities", "", "--official-deletion-policies", ""});
    }

    private void update(long serial, List<BanList.Entry> entries) {
        BanList list = new BanList("league", serial, now / 1000, now / 1000 + 3600, entries);
        Assertions.assertEquals("UPDATED", store.finish(store.find("league"), new ListFetcher.Response(200, null, list.sign(signer)), now));
    }

    /** @return A real region command after hub framing and compression. */

    private Admin.Command policy() {
        AdminController.install(Policies.command(storage.sql));
        channel.runPendingTasks();
        OutgoingPacket packet = channel.readOutbound();
        InputBuffer payload = new InputBuffer(packet.toByteArray());
        Assertions.assertEquals(Packets.ADMIN.ordinal(), payload.readUnsignedByte());
        Assertions.assertEquals(Admin.Op.APPLY, AdminPacket.opcode(payload));
        return new AdminPacket.Reader().read(payload, Admin.Command.class, Admin.REPORT_BYTES);
    }

    private void checkCount(int count) {
        InputBuffer packet = new InputBuffer(ServerController.getRegionsPacket().toByteArray());
        Assertions.assertEquals(Packets.REGIONS.ordinal(), packet.readUnsignedByte());
        Assertions.assertEquals(count, packet.readUnsignedByte());
        Assertions.assertEquals(count, ServerController.getCount());
        Assertions.assertEquals(2, ServerController.registered().size());
    }

    private void event(Opcodes.Servers opcode) {
        OutgoingPacket packet = watcher.readOutbound();
        InputBuffer received = new InputBuffer(packet.toByteArray());
        Assertions.assertEquals(Packets.SERVERS.ordinal(), received.readUnsignedByte());
        Assertions.assertEquals(opcode.ordinal(), received.readUnsignedByte());
        Assertions.assertEquals(optedIn.getId(), received.readInt());
    }

    @Nested
    @DisplayName("Official regions")
    class ListingTests {
        @Test
        @DisplayName("An approved feed alone cannot list a region without a deletion policy")
        void testPolicyRequired() {
            Environment.load(new String[]{"--official-deletion-policies", ""});
            update(1, List.of());
            Assertions.assertEquals(0, policy().request());
            checkCount(0);
        }

        @Test
        @DisplayName("Only a current receipt for the negotiated channel publishes a region, even when another has the official badge")
        void testPublication() {
            checkCount(0);
            Assertions.assertEquals(0, policy().request());
            ServerController.status(optedIn, 2, 1, Clock.now());
            Assertions.assertNull(watcher.readOutbound());
            update(1, List.of());
            Admin.Command first = policy();
            Assertions.assertNotEquals(0, first.request());
            Assertions.assertEquals("", first.message());
            AdminController.acknowledge(other, new Admin.Reply(first.request(), "OK"));
            checkCount(0);
            update(2, List.of(new BanList.Entry("a".repeat(64), BanList.Action.BAN, "Test", now / 1000, 600, "Appeal", false)));
            Admin.Command replacement = policy();
            Assertions.assertTrue(replacement.policy().limits(0, "a".repeat(64), null).banned());
            AdminController.acknowledge(optedIn, new Admin.Reply(first.request(), "OK"));
            checkCount(0);
            AdminController.acknowledge(optedIn, new Admin.Reply(replacement.request(), "OK"));
            checkCount(1);
            event(Opcodes.Servers.ADDED);
            ServerController.status(optedIn, 3, 1, Clock.now());
            event(Opcodes.Servers.CHANGED);
            Assertions.assertEquals(0, policy().request());
            Assertions.assertNull(watcher.readOutbound());
            store.finish(store.find("league"), new ListFetcher.Response(0, null, ""), now + 1000);
            Assertions.assertTrue(policy().policy().limits(0, "a".repeat(64), null).banned());
            checkCount(0);
            event(Opcodes.Servers.REMOVED);
            Assertions.assertNull(legacy.readOutbound());
        }

        @Test
        @DisplayName("The hub pins issuer and key, rejects an excepted feed, and withdraws on revocation")
        void testEligibility() {
            String pin = "league=" + signer.publicKey();
            long until = now + 2000;
            Assertions.assertEquals(0, Eligibility.until("", now));
            Assertions.assertEquals(0, Eligibility.until(pin + "@" + now, now));
            Assertions.assertEquals(0, Eligibility.until("another=" + signer.publicKey() + "@" + until, now));
            Assertions.assertEquals(0, Eligibility.until("league=" + "b".repeat(64) + "@" + until, now));
            Assertions.assertEquals(until, Eligibility.until("other=" + signer.publicKey() + "@" + until + "," + pin + "@" + until, now));
            update(1, List.of());
            store.exception("league", "a".repeat(64), true);
            Assertions.assertEquals(0, policy().request());
            store.exception("league", "a".repeat(64), false);
            AdminController.acknowledge(optedIn, new Admin.Reply(policy().request(), "OK"));
            checkCount(1);
            store.revoke(signer.publicKey(), now);
            Assertions.assertEquals(0, policy().request());
            checkCount(0);
        }

        @Test
        @DisplayName("A silent API cannot extend a listing past the last deadline")
        void testOfflineExpiry() throws InterruptedException {
            long deadline = System.currentTimeMillis() + 250;
            Assertions.assertEquals(12, ServerController.offerPolicy(optedIn, 12, deadline, false));
            AdminController.acknowledge(optedIn, new Admin.Reply(12, "OK"));
            checkCount(1);
            event(Opcodes.Servers.ADDED);
            Thread.sleep(300);
            ServerController.sweep(Clock.now());
            event(Opcodes.Servers.REMOVED);
            checkCount(0);
        }
    }
}
