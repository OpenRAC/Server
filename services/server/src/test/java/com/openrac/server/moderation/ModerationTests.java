package com.openrac.server.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.IpPrefix;
import com.openrac.net.packets.model.Roles;

import java.net.InetSocketAddress;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.List;

/** Checks role hierarchy, scoped sanctions and recipient evidence. */

@DisplayName("Moderation")
class ModerationTests {
    @Test
    @DisplayName("Moderator wire compatibility, rank and temporary limits")
    void testModerator() {
        Assertions.assertEquals(0, Roles.MODERATOR.wire(4095));
        Assertions.assertEquals(5, Roles.MODERATOR.wire(8191));
        Assertions.assertEquals(3, Roles.ADMIN.wire(8191));
        Assertions.assertEquals(4, Roles.OWNER.wire(4095));
        Assertions.assertEquals(Roles.MODERATOR, Roles.resolve(Roles.MODERATOR, true, true));
        Assertions.assertEquals(Roles.ADMIN, Roles.MODERATOR.strongest(Roles.ADMIN));
        for (int kind : List.of(ModerationStore.CHAT, ModerationStore.VOICE, ModerationStore.KEY, ModerationStore.DEVICE)) {
            Assertions.assertTrue(GameAdmin.durationAllowed(Roles.MODERATOR, kind, 10080));
            for (int minutes : List.of(-1, 0, 10081, 43200))
                Assertions.assertFalse(GameAdmin.durationAllowed(Roles.MODERATOR, kind, minutes));
            Assertions.assertTrue(GameAdmin.durationAllowed(Roles.ADMIN, kind, 0));
        }
    }

    @Test
    @DisplayName("Election and delegation never elevate the target")
    void testElectionAndDelegationNeverElevateTheTarget() {
        for (Roles actor : Roles.values()) {
            for (Roles subject : Roles.values()) {
                for (Admin.Operation action : Admin.Operation.values()) Assertions.assertFalse(actor.permits(action, subject, true));
                Assertions.assertTrue(actor.permits(Admin.Operation.REPORT, subject, false));
                Assertions.assertEquals(actor.rank() > subject.rank(), actor.permits(Admin.Operation.KICK, subject, false));
                Assertions.assertEquals(actor.rank() > subject.rank() && actor.rank() >= Roles.MODERATOR.rank(),
                        actor.permits(Admin.Operation.MUTE_CHAT, subject, false));
                Assertions.assertEquals(actor == Roles.OWNER && subject.rank() < Roles.ADMIN.rank(), actor.permits(Admin.Operation.GRANT, subject, false));
                Assertions.assertEquals(actor == Roles.OWNER && subject == Roles.ADMIN, actor.permits(Admin.Operation.REVOKE, subject, false));
                Assertions.assertEquals(actor == Roles.OWNER && subject != Roles.OWNER, actor.permits(Admin.Operation.BAN_PREFIX, subject, false));
            }
        }
        Assertions.assertEquals(Roles.CREATOR, Roles.resolve(Roles.PLAYER, true, true));
        Assertions.assertEquals(Roles.HOST, Roles.resolve(Roles.PLAYER, false, true));
        Assertions.assertEquals(Roles.ADMIN, Roles.resolve(Roles.ADMIN, true, true));
    }

    @Test
    @DisplayName("Normalized prefixes and device stay on their own server")
    void testNormalizedPrefixesAndDeviceStayOnTheirOwnServer() {
        long until = System.currentTimeMillis() + 60_000;
        String scope = PlayerKeys.hash("A");
        String device = PlayerKeys.hash("install");
        String subnet = IpPrefix.canonical("2001:db8::ffee/64");
        Assertions.assertEquals(IpPrefix.canonical("2001:0db8:0:0::/64"), subnet);
        Assertions.assertEquals("192.0.2.128/25", IpPrefix.canonical("192.0.2.207/25"));
        for (String bad : List.of("localhost/24", "::1/0", "2001:db8::/129", "192.0.2.0/33", "fe80::1%en0/64"))
            Assertions.assertThrows(IllegalArgumentException.class, () -> IpPrefix.canonical(bad));

        Admin.Policy policy = new Admin.Policy(Admin.Settings.defaults, List.of(
                new Admin.Rule(PlayerKeys.hash("IP_PREFIX:" + subnet), until, true, false, false, scope, 64),
                new Admin.Rule(PlayerKeys.hash("DEVICE:" + device), until, true, false, false, scope, 0),
                new Admin.Rule(PlayerKeys.hash("ACCOUNT:3"), until, false, true, false, scope, 0),
                new Admin.Rule(PlayerKeys.hash("ACCOUNT:4"), until, false, false, true, scope, 0)),
                List.of(new Admin.Grant(scope, 4, Roles.OWNER)));
        Admin.Policy here = policy.forScope(scope);
        Admin.Policy elsewhere = policy.forScope(PlayerKeys.hash("B"));
        InetSocketAddress address = new InetSocketAddress("2001:db8::c", 1);
        InetSocketAddress other = new InetSocketAddress("2001:db8:0:1::c", 1);
        Assertions.assertTrue(here.limits(0, "", address).banned());
        Assertions.assertFalse(here.limits(0, "", other).banned());
        Assertions.assertTrue(here.limits(0, "", device, other).banned());
        Assertions.assertFalse(elsewhere.limits(0, "", device, address).banned());
        Assertions.assertEquals(Roles.OWNER, here.role(4));
        Assertions.assertEquals(Roles.PLAYER, elsewhere.role(4));
        Assertions.assertEquals(new Admin.Limits(0, until, 0), here.limits(3, "", other));
        Assertions.assertEquals(new Admin.Limits(0, 0, until), here.limits(4, "", other));
    }

    private static InputBuffer reference(Admin.Evidence... records) {
        ByteBuffer buffer = ByteBuffer.allocate(1 + records.length * 40);
        buffer.put((byte)records.length);
        for (Admin.Evidence proof : records) buffer.putLong(proof.id()).put(HexFormat.of().parseHex(proof.digest()));
        return new InputBuffer(buffer.flip());
    }

    @Test
    @DisplayName("Evidence is bound to recipient sender canonical bytes and time")
    void testEvidenceIsBoundToRecipientSenderCanonicalBytesAndTime() {
        Reports ledger = new Reports();
        Admin.Evidence line = Reports.record(new byte[]{42, 0, 127}, 50);
        Admin.Evidence event = Reports.record(new byte[]{1, 2, 3}, 1_900_000_000_000L);
        ledger.add(7, true, line, 50);
        ledger.add(7, false, event, 51);
        Assertions.assertNull(new Reports().match(7, reference(line), 60));
        Assertions.assertNull(ledger.match(6, reference(line), 60));
        Assertions.assertNull(ledger.match(7, reference(event), 60));
        Assertions.assertNull(ledger.match(7, reference(line, line), 60));
        Assertions.assertNull(ledger.match(7, reference(new Admin.Evidence(line.id(), 50, event.digest(), "")), 60));
        Assertions.assertThrows(BufferUnderflowException.class, () -> ledger.match(7, new InputBuffer(new byte[]{21}), 60));
        Assertions.assertEquals(List.of(line, event), ledger.match(7, reference(line), 60_051));
        Assertions.assertEquals(List.of(line), ledger.match(7, reference(line), 60_052));
        Assertions.assertNull(ledger.match(7, reference(line), 120_050));
        for (int i = 0; i < 100; i++) ledger.add(7, true, Reports.record(new byte[128], 130_000));
        ledger.add(7, true, Reports.record(new byte[8192], 130_000));
        Assertions.assertTrue(ledger.match(7, reference(), 130_000).isEmpty());
    }
}
