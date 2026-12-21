package com.openrac.server.moderation;

import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.IpPrefix;
import com.openrac.net.packets.model.Roles;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModerationTests {
    @Test
    void electionAndDelegationNeverElevateTheTarget() {
        for (Roles actor : Roles.values()) {
            for (Roles subject : Roles.values()) {
                for (var action : Admin.Operation.values()) assertFalse(actor.permits(action, subject, true));
                assertTrue(actor.permits(Admin.Operation.REPORT, subject, false));
                assertEquals(actor.compareTo(subject) > 0, actor.permits(Admin.Operation.KICK, subject, false));
                assertEquals(actor.compareTo(subject) > 0 && actor.compareTo(Roles.ADMIN) >= 0,
                        actor.permits(Admin.Operation.MUTE_CHAT, subject, false));
                assertEquals(actor == Roles.OWNER && subject.compareTo(Roles.ADMIN) < 0, actor.permits(Admin.Operation.GRANT, subject, false));
                assertEquals(actor == Roles.OWNER && subject == Roles.ADMIN, actor.permits(Admin.Operation.REVOKE, subject, false));
                assertEquals(actor == Roles.OWNER && subject != Roles.OWNER, actor.permits(Admin.Operation.BAN_PREFIX, subject, false));
            }
        }
        assertEquals(Roles.CREATOR, Roles.resolve(Roles.PLAYER, true, true));
        assertEquals(Roles.HOST, Roles.resolve(Roles.PLAYER, false, true));
        assertEquals(Roles.ADMIN, Roles.resolve(Roles.ADMIN, true, true));
    }

    @Test
    void normalizedPrefixesAndDeviceStayOnTheirOwnServer() {
        long until = System.currentTimeMillis() + 60_000;
        String scope = PlayerKeys.hash("A");
        String device = PlayerKeys.hash("install");
        String subnet = IpPrefix.canonical("2001:db8::ffee/64");
        assertEquals(IpPrefix.canonical("2001:0db8:0:0::/64"), subnet);
        assertEquals("192.0.2.128/25", IpPrefix.canonical("192.0.2.207/25"));
        for (String bad : List.of("localhost/24", "::1/0", "2001:db8::/129", "192.0.2.0/33", "fe80::1%en0/64"))
            assertThrows(IllegalArgumentException.class, () -> IpPrefix.canonical(bad));

        var policy = new Admin.Policy(Admin.Settings.defaults, List.of(
                new Admin.Rule(PlayerKeys.hash("IP_PREFIX:" + subnet), until, true, false, false, scope, 64),
                new Admin.Rule(PlayerKeys.hash("DEVICE:" + device), until, true, false, false, scope, 0),
                new Admin.Rule(PlayerKeys.hash("ACCOUNT:3"), until, false, true, false, scope, 0),
                new Admin.Rule(PlayerKeys.hash("ACCOUNT:4"), until, false, false, true, scope, 0)),
                List.of(new Admin.Grant(scope, 4, Roles.OWNER)));
        var here = policy.forScope(scope);
        var elsewhere = policy.forScope(PlayerKeys.hash("B"));
        var address = new InetSocketAddress("2001:db8::c", 1);
        var other = new InetSocketAddress("2001:db8:0:1::c", 1);
        assertTrue(here.limits(0, "", address).banned());
        assertFalse(here.limits(0, "", other).banned());
        assertTrue(here.limits(0, "", device, other).banned());
        assertFalse(elsewhere.limits(0, "", device, address).banned());
        assertEquals(Roles.OWNER, here.role(4));
        assertEquals(Roles.PLAYER, elsewhere.role(4));
        assertEquals(new Admin.Limits(0, until, 0), here.limits(3, "", other));
        assertEquals(new Admin.Limits(0, 0, until), here.limits(4, "", other));
    }

    private static InputBuffer reference(Admin.Evidence... records) {
        ByteBuffer buffer = ByteBuffer.allocate(1 + records.length * 40);
        buffer.put((byte)records.length);
        for (var proof : records) buffer.putLong(proof.id()).put(HexFormat.of().parseHex(proof.digest()));
        return new InputBuffer(buffer.flip());
    }

    @Test
    void evidenceIsBoundToRecipientSenderCanonicalBytesAndTime() {
        Reports ledger = new Reports();
        var line = Reports.record(new byte[]{42, 0, 127}, 50);
        var event = Reports.record(new byte[]{1, 2, 3}, 51);
        ledger.add(7, true, line);
        ledger.add(7, false, event);
        assertNull(new Reports().match(7, reference(line), 60));
        assertNull(ledger.match(6, reference(line), 60));
        assertNull(ledger.match(7, reference(event), 60));
        assertNull(ledger.match(7, reference(line, line), 60));
        assertNull(ledger.match(7, reference(new Admin.Evidence(line.id(), 50, event.digest(), "")), 60));
        assertThrows(BufferUnderflowException.class, () -> ledger.match(7, new InputBuffer(new byte[]{21}), 60));
        assertEquals(List.of(line, event), ledger.match(7, reference(line), 60_051));
        assertEquals(List.of(line), ledger.match(7, reference(line), 60_052));
        assertNull(ledger.match(7, reference(line), 120_050));
        for (int i = 0; i < 100; i++) ledger.add(7, true, Reports.record(new byte[128], 130_000));
        ledger.add(7, true, Reports.record(new byte[8192], 130_000));
        assertTrue(ledger.match(7, reference(), 130_000).isEmpty());
    }
}
