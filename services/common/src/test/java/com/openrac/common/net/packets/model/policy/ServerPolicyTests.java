package com.openrac.common.net.packets.model.policy;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.utils.IpPrefix;
import com.openrac.common.utils.auth.PlayerKeys;

import java.net.InetSocketAddress;
import java.util.List;

/**
 * Which players a policy covers, by network, device and account, on their own server only.
 */

@DisplayName("Server policy")
class ServerPolicyTests {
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

        ServerPolicy policy = new ServerPolicy(ServerSettings.defaults, List.of(
                new PolicyRule(PlayerKeys.hash("IP_PREFIX:" + subnet), until, true, false, false, scope, 64),
                new PolicyRule(PlayerKeys.hash("DEVICE:" + device), until, true, false, false, scope, 0),
                new PolicyRule(PlayerKeys.hash("ACCOUNT:3"), until, false, true, false, scope, 0),
                new PolicyRule(PlayerKeys.hash("ACCOUNT:4"), until, false, false, true, scope, 0)),
                List.of(new RoleGrant(scope, 4, Roles.OWNER)));
        ServerPolicy here = policy.forScope(scope);
        ServerPolicy elsewhere = policy.forScope(PlayerKeys.hash("B"));
        InetSocketAddress address = new InetSocketAddress("2001:db8::c", 1);
        InetSocketAddress other = new InetSocketAddress("2001:db8:0:1::c", 1);
        Assertions.assertTrue(here.limits(0, "", address).banned());
        Assertions.assertFalse(here.limits(0, "", other).banned());
        Assertions.assertTrue(here.limits(0, "", device, other).banned());
        Assertions.assertFalse(elsewhere.limits(0, "", device, address).banned());
        Assertions.assertEquals(Roles.OWNER, here.role(4));
        Assertions.assertEquals(Roles.PLAYER, elsewhere.role(4));
        Assertions.assertEquals(new SanctionLimits(0, until, 0), here.limits(3, "", other));
        Assertions.assertEquals(new SanctionLimits(0, 0, until), here.limits(4, "", other));
    }
}
