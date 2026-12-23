package com.openrac.api;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.api.database.Storage;
import com.openrac.common.moderation.BanList;
import com.openrac.common.moderation.BanListFetcher;
import com.openrac.common.moderation.BanListSubscriptions;
import com.openrac.common.moderation.Eligibility;
import com.openrac.common.moderation.Policies;
import com.openrac.common.net.codec.AdminMessageReader;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.admin.AdminReply;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.controllers.CommandController;
import com.openrac.hub.controllers.ListingController;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.controllers.ServerController;
import com.openrac.hub.model.GameServer;

import java.util.List;

/**
 * Follows a signed ban list from the API's database to the hub's public list of servers.
 */

@DisplayName("Official hub publication")
class BanListPublicationTests {
    private final EmbeddedChannel channel = new EmbeddedChannel();
    private final EmbeddedChannel watcher = new EmbeddedChannel();
    private final EmbeddedChannel legacy = new EmbeddedChannel();
    private final long now = System.currentTimeMillis();
    private final Storage storage = new Storage("", "", "");
    private final BanListSubscriptions store = new BanListSubscriptions(storage.getSql());
    private ServerKey signer;
    private GameServer optedIn;
    private GameServer other;

    @BeforeEach
    void configure() throws Exception {
        signer = TestKeys.create();
        Environment.load(new String[]{"--official-hub", "true", "--ban-list-authorities", "league=" + signer.publicKey(),
                "--official-deletion-policies", ":7770=https://league.example/delete"});
        ListingController.watch(watcher, false);
        optedIn = ServerController.add(channel, "CA", "Region", "", 7770, 0, Clock.now());
        optedIn.negotiate("1", AdminConstants.TELEMETRY_V1 | AdminConstants.ACTIONS, false);
        other = ServerController.add(legacy, "US", "Legacy", "", 7771, 1, Clock.now());
        other.negotiate("1", AdminConstants.TELEMETRY_V1, true);
        store.add("league", "https://lists.example/league", signer.publicKey());
    }

    @AfterEach
    void close() {
        ServerController.remove(optedIn);
        ServerController.remove(other);
        channel.finishAndReleaseAll();
        legacy.finishAndReleaseAll();
        watcher.finishAndReleaseAll();
        PolicyController.install(new AdminCommand(0, AdminAction.POLICY, 0, "", 0, "", ServerPolicy.open));
        storage.close();
        Environment.load(new String[]{"--official-hub", "false", "--ban-list-authorities", "", "--official-deletion-policies", ""});
    }

    private void update(long serial, List<BanList.Entry> entries) {
        BanList list = new BanList("league", serial, now / 1000, now / 1000 + 3600, entries);
        Assertions.assertEquals("UPDATED", store.finish(store.find("league"), new BanListFetcher.Response(200, null, list.sign(signer)), now));
    }

    /** @return A real region command after hub framing and compression. */

    private AdminCommand policy() {
        PolicyController.install(Policies.createCommand(storage.getSql()));
        channel.runPendingTasks();
        OutgoingPacket packet = channel.readOutbound();
        InputBuffer payload = new InputBuffer(packet.toByteArray());
        Assertions.assertEquals(Packets.ADMIN.ordinal(), payload.readUnsignedByte());
        Assertions.assertEquals(AdminOpcode.APPLY, AdminOpcode.read(payload));
        return new AdminMessageReader().read(payload, AdminCommand.class, AdminConstants.REPORT_BYTES);
    }

    private void checkCount(int count) {
        InputBuffer packet = new InputBuffer(ListingController.createRegionsPacket().toByteArray());
        Assertions.assertEquals(Packets.REGIONS.ordinal(), packet.readUnsignedByte());
        Assertions.assertEquals(count, packet.readUnsignedByte());
        Assertions.assertEquals(count, ListingController.getCount());
        Assertions.assertEquals(2, ServerController.getServers().size());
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
            ServerController.updateStatus(optedIn, 2, 1, Clock.now(), null);
            Assertions.assertNull(watcher.readOutbound());
            update(1, List.of());
            AdminCommand first = policy();
            Assertions.assertNotEquals(0, first.request());
            Assertions.assertEquals("", first.message());
            CommandController.acknowledge(other, new AdminReply(first.request(), "OK"));
            checkCount(0);
            update(2, List.of(new BanList.Entry("a".repeat(64), BanList.Action.BAN, "Test", now / 1000, 600, "Appeal", false)));
            AdminCommand replacement = policy();
            Assertions.assertTrue(replacement.policy().limits(0, "a".repeat(64), null).banned());
            CommandController.acknowledge(optedIn, new AdminReply(first.request(), "OK"));
            checkCount(0);
            CommandController.acknowledge(optedIn, new AdminReply(replacement.request(), "OK"));
            checkCount(1);
            event(Opcodes.Servers.ADDED);
            ServerController.updateStatus(optedIn, 3, 1, Clock.now(), null);
            event(Opcodes.Servers.CHANGED);
            Assertions.assertEquals(0, policy().request());
            Assertions.assertNull(watcher.readOutbound());
            store.finish(store.find("league"), new BanListFetcher.Response(0, null, ""), now + 1000);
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
            Assertions.assertEquals(0, Eligibility.getDeadline("", now));
            Assertions.assertEquals(0, Eligibility.getDeadline(pin + "@" + now, now));
            Assertions.assertEquals(0, Eligibility.getDeadline("another=" + signer.publicKey() + "@" + until, now));
            Assertions.assertEquals(0, Eligibility.getDeadline("league=" + "b".repeat(64) + "@" + until, now));
            Assertions.assertEquals(until, Eligibility.getDeadline("other=" + signer.publicKey() + "@" + until + "," + pin + "@" + until, now));
            update(1, List.of());
            store.setException("league", "a".repeat(64), true);
            Assertions.assertEquals(0, policy().request());
            store.setException("league", "a".repeat(64), false);
            CommandController.acknowledge(optedIn, new AdminReply(policy().request(), "OK"));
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
            CommandController.acknowledge(optedIn, new AdminReply(12, "OK"));
            checkCount(1);
            event(Opcodes.Servers.ADDED);
            Thread.sleep(300);
            ServerController.sweep(Clock.now());
            event(Opcodes.Servers.REMOVED);
            checkCount(0);
        }
    }
}
