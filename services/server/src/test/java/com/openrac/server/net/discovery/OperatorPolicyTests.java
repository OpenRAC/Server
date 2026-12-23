package com.openrac.server.net.discovery;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.net.packets.game.out.PolicyStatusPacket;

import java.util.List;

/**
 * The rules, privacy text and recommendations an operator may set.
 */

@DisplayName("Operator policy")
class OperatorPolicyTests {
    @Test
    @DisplayName("A hidden server never advertises peers")
    void testHidden() {
        OperatorPolicy policy = new OperatorPolicy(true, true, "Play fair.", "No chat logs.", List.of("other.test:7770"));
        Assertions.assertEquals("bf3359918ac1a99b8288b9e70ebc167632138cfb343b161d7291ee4d31406cc1", policy.getHash());
        InputBuffer reply = new InputBuffer(new PolicyStatusPacket(policy, 12).toByteArray());
        Assertions.assertEquals(16, reply.readUnsignedByte());
        Assertions.assertEquals(1, reply.readUnsignedByte());
        Assertions.assertEquals(3, reply.readUnsignedByte());
        Assertions.assertEquals(12, reply.readInt());
        reply.readString();
        reply.readString();
        Assertions.assertEquals("Play fair.", reply.readString());
        Assertions.assertEquals("No chat logs.", reply.readString());
        Assertions.assertEquals(0, reply.readUnsignedByte());
        Assertions.assertEquals(0, reply.size());
    }

    @Test
    @DisplayName("Rules, privacy and recommendations are bounded")
    void testBounds() {
        Assertions.assertEquals(List.of("[::1]:7770", "server.test:80"), OperatorPolicy.parseRecommendations("[::1]:7770, server.test:80,server.test:80"));
        for (String bad : List.of("host", "host:0", "host:99999", "a@b:1", "a:1/path", "a:1,b:1,c:1,d:1,e:1,f:1,g:1,h:1,i:1"))
            Assertions.assertThrows(IllegalArgumentException.class, () -> OperatorPolicy.parseRecommendations(bad));
        for (String bad : List.of("", "a\nb", "é".repeat(513)))
            Assertions.assertThrows(IllegalArgumentException.class, () -> new OperatorPolicy(false, false, bad, "Privacy", List.of()));
    }
}
