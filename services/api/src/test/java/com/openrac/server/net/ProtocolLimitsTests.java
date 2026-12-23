package com.openrac.server.net;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.TestKeys;
import com.openrac.api.ChatText;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.home.HomeStorage;
import com.openrac.hub.home.ProfileStore;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.server.Server;
import com.openrac.server.chat.PlayerCard;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;

/** Deterministic wire examples for the sizes accepted by the game and home services. */

@DisplayName("Protocol limits")
class ProtocolLimitsTests {
    @Test
    @DisplayName("Text counts UTF-8 bytes and quick messages use a single preset")
    void testChat() {
        String text = "é".repeat(64);
        OutputBuffer frame = new OutputBuffer();
        frame.writeUnsignedByte(Packets.CHAT2.ordinal());
        frame.writeInt(7);
        frame.writeUnsignedByte(2);
        frame.writeUnsignedByte(0);
        frame.writeInt(1);
        frame.writeBytes(text.getBytes(StandardCharsets.UTF_8));
        Assertions.assertEquals(new ChatText(7, 2, text), ChatText.read(new InputBuffer(frame.toByteArray()), 128));
        frame.writeUnsignedByte(65);
        Assertions.assertNull(ChatText.read(new InputBuffer(frame.toByteArray()), 128));
        byte[] preset = java.util.Arrays.copyOf(frame.toByteArray(), 12);
        preset[6] = 1;
        preset[11] = 7;
        Assertions.assertEquals("On my way", ChatText.read(new InputBuffer(preset), 128).text());
        preset[11] = 8;
        Assertions.assertNull(ChatText.read(new InputBuffer(preset), 128));
    }

    @Test
    @DisplayName("Cards allow a 16 byte label and 32 byte version and build")
    void testCard() {
        PlayerCard full = PlayerCard.read(card(16, 32, 32, 5));
        Assertions.assertEquals("A".repeat(16), full.label());
        Assertions.assertEquals(5, full.input());
        Assertions.assertNull(PlayerCard.read(card(16, 32, 32, 6)));
        Assertions.assertThrows(BufferUnderflowException.class, () -> PlayerCard.read(card(17, 32, 32, 5)));
        Assertions.assertThrows(BufferUnderflowException.class, () -> PlayerCard.read(card(16, 33, 32, 5)));
        Assertions.assertThrows(BufferUnderflowException.class, () -> PlayerCard.read(card(16, 32, 33, 5)));
    }

    private static InputBuffer card(int label, int version, int build, int input) {
        OutputBuffer out = new OutputBuffer();
        out.writeUnsignedByte(4);
        out.writeString("A".repeat(label));
        out.writeUnsignedByte(input);
        out.writeString("B".repeat(version));
        out.writeString("C".repeat(build));
        out.writeUnsignedByte(1);
        out.writeString("none");
        out.writeUnsignedByte(1);
        return new InputBuffer(out.toByteArray());
    }

    @Test
    @DisplayName("A signed device link round trips and profile requests stop at 31500 bytes")
    void testProfile() throws Exception {
        ServerKey owner = TestKeys.create();
        String device = TestKeys.create().publicKey();
        String body = "openrac-id-v1:" + owner.publicKey() + ":2:link:" + owner.publicKey() + ":" + device + ":0";
        Assertions.assertEquals(device, Change.read(TestKeys.sign(body, owner)).value());
        Assertions.assertThrows(IllegalArgumentException.class, () -> Change.read("x".repeat(1025)));
        try (NameLog log = new NameLog(owner.publicKey(), Set.of(), null)) {
            ProfileStore profiles = new ProfileStore(owner, log, new HomeStorage(null));
            String lookup = "copy:" + "a".repeat(31495);
            Assertions.assertEquals("missing", profiles.request(lookup, 0, null));
            Assertions.assertThrows(IllegalArgumentException.class, () -> profiles.request(lookup + "a", 0, null));
        }
    }

    @Test
    @Timeout(20)
    @DisplayName("A negotiated game link accepts one and 350 encoded voice bytes")
    void testVoice(@TempDir Path directory) throws Exception {
        int port = RelayLoad.configure(directory);
        Server server = new Server();
        try {
            server.start("127.0.0.1", port);
            RelayLoad.voiceLimits(port, directory);
        } finally {
            server.stop();
        }
    }
}
