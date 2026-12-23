package com.openrac.server.net;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.database.social.MemoryHomeDao;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.social.MirrorSettings;
import com.openrac.hub.social.SocialHomes;
import com.openrac.server.Engine;
import com.openrac.server.game.chat.PlayerCard;

import java.nio.BufferUnderflowException;
import java.nio.file.Path;
import java.util.Set;

/**
 * Deterministic wire examples for the sizes the game and home services accept.
 */

@DisplayName("Protocol limits")
class ProtocolLimitsTests {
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

    /**
     * @param label How many letters the player's label has.
     * @param version How many the game's version has.
     * @param build How many its build has.
     * @param input The controller's number.
     * @return A card as games send it.
     */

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
            SocialHomes profiles = new SocialHomes(owner, log, new MemoryHomeDao(), MirrorSettings.load(), () -> 0);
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
        Engine server = new Engine();
        try {
            server.start("127.0.0.1", port);
            RelayLoad.voiceLimits(port, directory);
        } finally {
            server.stop();
        }
    }
}
