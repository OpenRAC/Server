package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.menus.UiMenu;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.game.ui.MenuFixture;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Asking for a game's menus and choosing in them: which description serves, and the notices that
 * answer an action.
 */

@DisplayName("Ui Controller")
class UiControllerTests extends MenuFixture {
    @Test
    @DisplayName("The server says it answers UI requests")
    public void testFeatureBit() {
        Assertions.assertEquals(CapabilityConstants.FEATURE_UI, connect("Ratchet").features & CapabilityConstants.FEATURE_UI);
    }

    @Test
    @DisplayName("An unknown UI opcode closes the connection")
    public void testServerOpcodeRejected() {
        Client client = connect("Ratchet");

        client.send(new UiPacket(Opcodes.Ui.NOTICE, "x"));

        Assertions.assertFalse(client.channel.isActive());
    }

    @Test
    @DisplayName("Typed text over the limit or with control characters closes the connection")
    void testTypedText() {
        for (String text : List.of("x".repeat(201), "a\nb")) {
            Client client = connect("Ratchet");
            client.send(new UiPacket("team", 0, text));
            Assertions.assertFalse(client.channel.isActive());
        }
    }

    @Test
    @DisplayName("Menu publications omit invalid files and private dictionaries")
    void testMenuPublication() throws IOException {
        write("rac3", "invalid");
        write("rac3-pal-1", """
                {"schema":1,"revision":17,"server":{"notices":{"hint":"Private"}}}
                """);
        List<UiMenu> menus = UiController.getMenus().items();
        Assertions.assertEquals(4, menus.size());
        Assertions.assertEquals("BUILTIN", menus.getFirst().source());
        Assertions.assertEquals("rac4", menus.get(1).family());
        Assertions.assertEquals("VALID", menus.get(1).validation());
        Assertions.assertEquals("INVALID", menus.get(2).validation());
        Assertions.assertTrue(menus.get(2).json().isEmpty());
        Assertions.assertEquals(17, menus.getLast().revision());
        Assertions.assertFalse(menus.toString().contains("Private"));
    }

    @Test
    @DisplayName("Up Your Arsenal gets its built-in description of the game's own menus")
    public void testBuiltIn() {
        InputBuffer payload = get(connect("Ratchet"), "rac3-pal-1");

        Assertions.assertEquals(3, payload.readInt());

        String json = new String(payload.readRemainingBytes(), StandardCharsets.UTF_8);

        Assertions.assertTrue(json.contains("\"game_list\""));
        Assertions.assertTrue(json.contains("Welcome to OpenRAC multiplayer servers!"));
        Assertions.assertTrue(json.contains("PAL and NTSC players can now play together in one lobby!"));
    }

    @Test
    @DisplayName("A game without a description gets none")
    public void testNone() {
        InputBuffer payload = get(connect("Ratchet"), "rac1-60-1");

        Assertions.assertEquals(0, payload.readInt());
        Assertions.assertEquals(0, payload.readRemainingBytes().length);
    }

    @Test
    @DisplayName("A family's file wins over its game's, which wins over the built-in one")
    public void testFallbacks() throws IOException {
        write("rac3", "{\"schema\": 1, \"revision\": 5}");
        write("rac3-pal-1", "{\"schema\": 1, \"revision\": 7}");

        Assertions.assertEquals(7, get(connect("Ratchet"), "rac3-pal-1").readInt());
        Assertions.assertEquals(5, get(connect("Clank"), "rac3-ntsc-1").readInt());
    }

    @Test
    @DisplayName("Invalid files are skipped and the next description serves")
    public void testInvalidSkipped() throws IOException {
        write("rac3", "{\"schema\": 2, \"revision\": 5}");
        write("rac3-pal-1", "[1, 2]");

        Assertions.assertEquals(3, get(connect("Ratchet"), "rac3-pal-1").readInt());
    }

    @Test
    @DisplayName("A command-shaped action can only return its configured notice")
    void testActionIsOnlyANotice() throws IOException {
        write("rac3", """
                {"schema":1,"server":{"notices":{"kick":"Just a notice"}}}
                """);
        Client client = connect("Clank");
        get(client, "rac3-60-1");
        client.send(new UiPacket("kick", 1));
        InputBuffer payload = client.receive(Packets.UI);
        Assertions.assertEquals(Opcodes.Ui.NOTICE, Opcodes.Ui.get(payload.readUnsignedByte()));
        Assertions.assertEquals("Just a notice", payload.readString());
        Assertions.assertTrue(client.channel.isActive());
        client.send(new UiPacket("ban", 1));
        client.assertSilent();
    }

    @Test
    @DisplayName("An action the description names is answered with its notice")
    public void testNotice() throws IOException {
        write("rac3", "{\"schema\": 1, \"server\": {\"notices\": {\"vote\": \"Vote counted\"}}}");

        Client client = connect("Ratchet");

        get(client, "rac3-pal-1");
        client.send(new UiPacket("vote", 1));

        InputBuffer payload = client.receive(Packets.UI);

        Assertions.assertEquals(Opcodes.Ui.NOTICE, Opcodes.Ui.get(payload.readUnsignedByte()));
        Assertions.assertEquals("Vote counted", payload.readString());
    }

    @Test
    @DisplayName("An action without a notice, or before any description, gets no answer")
    public void testSilent() throws IOException {
        write("rac3", "{\"schema\": 1, \"server\": {\"notices\": {\"vote\": \"Vote counted\"}}}");

        Client early = connect("Ratchet");

        early.send(new UiPacket("vote", 1));
        early.assertSilent();

        Client client = connect("Clank");

        get(client, "rac3-pal-1");
        client.send(new UiPacket("other", 0));
        client.assertSilent();
    }
}
