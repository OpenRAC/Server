package com.openrac.server.net.discovery;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.server.net.discovery.ServiceRecord.Question;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * DNS-SD on captured bytes, without sending any multicast traffic.
 */

@DisplayName("Service record")
class ServiceRecordTests {
    private static String name(ByteBuffer message) {
        StringBuilder result = new StringBuilder();
        for (int size = message.get() & 255; size > 0; size = message.get() & 255) {
            if (!result.isEmpty()) result.append('.');
            result.append(StandardCharsets.US_ASCII.decode(message.slice(message.position(), size)));
            message.position(message.position() + size);
        }
        return result.toString();
    }

    @Test
    @DisplayName("The launcher's PTR query receives an instance, endpoint and address")
    void testDiscovery() throws Exception {
        byte[] ip = {(byte) 192, 0, 2, 7};
        ServiceRecord service = new ServiceRecord(ip, 7770);
        Assertions.assertTrue(service.isLocal(InetAddress.ofLiteral("192.0.2.1"), 24));
        Assertions.assertFalse(service.isLocal(InetAddress.ofLiteral("192.0.3.1"), 24));
        byte[] bytes = HexFormat.of().parseHex("000000000001000000000000085f6f70656e726163045f746370056c6f63616c00000c0001");
        for (int i = 0; i < bytes.length; i++) Assertions.assertEquals(Question.NONE, service.readQuestion(ByteBuffer.wrap(bytes, 0, i)));
        Assertions.assertEquals(Question.MULTICAST, service.readQuestion(ByteBuffer.wrap(bytes)));
        ByteBuffer reply = ByteBuffer.wrap(service.createAnswer(0, 10, ByteBuffer.wrap(bytes, 12, bytes.length - 12)));
        Assertions.assertEquals(0x8400, reply.getInt());
        Assertions.assertEquals(1, reply.getShort());
        Assertions.assertEquals(4, reply.getShort());
        reply.position(bytes.length);
        String instance = "", host = "";
        for (int type : new int[]{12, 33, 16, 1}) {
            String owner = name(reply);
            Assertions.assertEquals(type, reply.getShort());
            Assertions.assertEquals(1, reply.getShort());
            Assertions.assertEquals(10, reply.getInt());
            int length = reply.getShort();
            int end = reply.position() + length;
            if (type == 12) {
                Assertions.assertEquals("_openrac._tcp.local", owner);
                instance = name(reply);
                Assertions.assertTrue(instance.endsWith("." + owner));
            } else if (type == 33) {
                Assertions.assertEquals(instance, owner);
                Assertions.assertEquals(0, reply.getInt());
                Assertions.assertEquals(7770, reply.getShort());
                host = name(reply);
            } else if (type == 16) Assertions.assertEquals(0, reply.get());
            else {
                Assertions.assertEquals(host, owner);
                Assertions.assertEquals(ByteBuffer.wrap(ip).getInt(), reply.getInt());
            }
            Assertions.assertEquals(end, reply.position());
        }
        Assertions.assertFalse(reply.hasRemaining());
        bytes[12] = (byte) 192;
        Assertions.assertEquals(Question.NONE, service.readQuestion(ByteBuffer.wrap(bytes)));
    }
}
