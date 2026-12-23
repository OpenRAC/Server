package com.openrac.net.packets.model;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.out.ErrorPacket;

/**
 * Mod declarations are optional only at a field boundary.
 */

@DisplayName("Admission policy")
public class AdmissionPolicyTests {
    @Nested
    @DisplayName("Mod declaration")
    class ModDeclarationTests {
        @Test
        @DisplayName("Only a missing or exact none declaration passes")
        void testOldAndNew() {
            InputBuffer missing = new InputBuffer(new byte[0]);
            Assertions.assertTrue(AdmissionPolicy.accepts(missing, true));
            Assertions.assertFalse(AdmissionPolicy.accepts(missing, false));

            for (String state : new String[]{"none", "", "none,mod", "mods", "NONE", "none ", "none\0"}) {
                OutputBuffer output = new OutputBuffer();
                output.writeString(state);
                Assertions.assertEquals(state.equals("none"), AdmissionPolicy.accepts(new InputBuffer(output.toByteArray()), true));
            }
            Assertions.assertFalse(AdmissionPolicy.accepts(new InputBuffer(new byte[]{0}), true));
            Assertions.assertFalse(AdmissionPolicy.accepts(new InputBuffer(new byte[]{0, 4, 110}), true));
        }

        @Test
        @DisplayName("Extended clients cannot omit their mod declaration")
        void requireDeclaration() {
            EmbeddedChannel channel = new EmbeddedChannel();
            Assertions.assertFalse(AdmissionPolicy.admit(channel, new InputBuffer(new byte[0]), NetworkConstants.CLIENT_EXTENDED));
            ErrorPacket error = channel.readOutbound();
            Assertions.assertEquals(Opcodes.Error.MODS, error.getReason());
            Assertions.assertFalse(channel.isActive());
            channel.finishAndReleaseAll();
        }

        @Test
        @DisplayName("A mod declaration gets the MODS error and a close")
        void testRefusesBeforeLogin() {
            EmbeddedChannel channel = new EmbeddedChannel();
            Assertions.assertFalse(AdmissionPolicy.admit(channel, new InputBuffer(new byte[]{0, 0}), 0));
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
