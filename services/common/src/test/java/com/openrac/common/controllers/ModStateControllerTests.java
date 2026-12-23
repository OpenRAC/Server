package com.openrac.common.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.system.constants.CapabilityConstants;

/**
 * Mod declarations are optional only at a field boundary.
 */

@DisplayName("Mod state")
public class ModStateControllerTests {
    @Nested
    @DisplayName("Mod declaration")
    class ModDeclarationTests {
        @Test
        @DisplayName("Only a missing or exact none declaration passes")
        void testOldAndNew() {
            InputBuffer missing = new InputBuffer(new byte[0]);
            Assertions.assertTrue(ModStateController.accepts(missing, true));
            Assertions.assertFalse(ModStateController.accepts(missing, false));

            for (String state : new String[]{"none", "", "none,mod", "mods", "NONE", "none ", "none\0"}) {
                OutputBuffer output = new OutputBuffer();
                output.writeString(state);
                Assertions.assertEquals(state.equals("none"), ModStateController.accepts(new InputBuffer(output.toByteArray()), true));
            }
            Assertions.assertFalse(ModStateController.accepts(new InputBuffer(new byte[]{0}), true));
            Assertions.assertFalse(ModStateController.accepts(new InputBuffer(new byte[]{0, 4, 110}), true));
        }

        @Test
        @DisplayName("Extended clients cannot omit their mod declaration")
        void requireDeclaration() {
            EmbeddedChannel channel = new EmbeddedChannel();
            Assertions.assertFalse(ModStateController.admit(channel, new InputBuffer(new byte[0]), CapabilityConstants.CLIENT_EXTENDED));
            ErrorPacket error = channel.readOutbound();
            Assertions.assertEquals(Opcodes.Error.MODS, error.getReason());
            Assertions.assertFalse(channel.isActive());
            channel.finishAndReleaseAll();
        }

        @Test
        @DisplayName("A mod declaration gets the MODS error and a close")
        void testRefusesBeforeLogin() {
            EmbeddedChannel channel = new EmbeddedChannel();
            Assertions.assertFalse(ModStateController.admit(channel, new InputBuffer(new byte[]{0, 0}), 0));
            ErrorPacket error = channel.readOutbound();
            InputBuffer reply = new InputBuffer(error.toByteArray());
            Assertions.assertEquals(Packets.ERROR.ordinal(), reply.readUnsignedByte());
            Assertions.assertEquals(17, Opcodes.Error.MODS.ordinal());
            Assertions.assertEquals(17, reply.readUnsignedByte());
            Assertions.assertTrue(reply.readString().contains("Turn off mods"));
            Assertions.assertFalse(channel.isActive());
            channel.finishAndReleaseAll();
        }
    }
}
