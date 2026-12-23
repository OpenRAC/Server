package com.openrac.server.net.packets.game.in;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.CommandResult;
import com.openrac.server.game.moderation.Players;
import com.openrac.server.game.session.Session;

import java.nio.BufferUnderflowException;
import java.util.Arrays;

/**
 * A creator's decisions from the game's admin menu, and packets cut short or altered.
 */

@DisplayName("Game admin packet")
class IncomingGameAdminPacketTests {
    @Test
    @DisplayName("Game only mutes and hierarchy")
    void testGameOnlyMutesAndHierarchy() {
        Session creator = Players.create("Host", Players.OWNER_KEY), target = Players.create("Guest", Players.PLAYER_KEY);
        try {
            PartyController.create(creator, "", "rac3-60-1", 1, 4);
            MembershipController.join(target, creator.getParty().getCode(), "rac3-60-1", 1);
            Assertions.assertSame(creator.getParty(), target.getParty());
            Assertions.assertEquals(Roles.CREATOR, RoleController.getRole(creator));
            Assertions.assertEquals(64, AdminPowers.toMask(AdminPowers.find(target, creator)));
            Assertions.assertEquals(CommandResult.REFUSED, IncomingGameAdminPacket.run(creator, action(3, target, 60)));
            Assertions.assertEquals(CommandResult.REFUSED, IncomingGameAdminPacket.run(target, action(1, creator, 60)));
            Assertions.assertThrows(BufferUnderflowException.class, () -> IncomingGameAdminPacket.run(creator, action(1, target, 7)));
            Assertions.assertEquals(CommandResult.ACCEPTED, IncomingGameAdminPacket.run(creator, action(1, target, 60)));
            Assertions.assertTrue(target.getAccess().isChatMuted());
            Assertions.assertFalse(target.getAccess().isVoiceMuted());
            Assertions.assertEquals(CommandResult.ACCEPTED, IncomingGameAdminPacket.run(creator, action(2, target, 0)));
            Assertions.assertTrue(target.getAccess().isVoiceMuted());
            MembershipController.leave(target);
            Assertions.assertFalse(target.getAccess().isChatMuted());
            Assertions.assertFalse(target.getAccess().isVoiceMuted());
            MembershipController.join(target, creator.getParty().getCode(), "rac3-60-1", 1);
            Assertions.assertTrue(target.getAccess().isChatMuted());
            Assertions.assertTrue(target.getAccess().isVoiceMuted());
            MembershipController.leave(target);
            MembershipController.leave(creator);
            PartyController.create(target, "", "rac3-60-1", 1, 4);
            Assertions.assertFalse(target.getAccess().isChatMuted());
            Assertions.assertFalse(target.getAccess().isVoiceMuted());
        } finally {
            MembershipController.leave(target);
            MembershipController.leave(creator);
        }
    }

    @Test
    @DisplayName("Packet bounds")
    void testPacketBounds() {
        Session actor = Players.create("Actor", Players.OWNER_KEY);
        Session target = Players.create("Other", Players.PLAYER_KEY);
        byte[] bytes = action(1, target, 60).readRemainingBytes();
        for (int i = 0; i < bytes.length; ++i) {
            InputBuffer input = new InputBuffer(Arrays.copyOf(bytes, i));
            Assertions.assertThrows(BufferUnderflowException.class, () -> IncomingGameAdminPacket.run(actor, input));
        }
        for (int i = 0; i < 256; ++i) {
            bytes[1] = (byte)i;
            InputBuffer input = new InputBuffer(Arrays.copyOf(bytes, bytes.length + 1));
            Assertions.assertThrows(BufferUnderflowException.class, () -> IncomingGameAdminPacket.run(actor, input));
        }
    }

    private InputBuffer action(int kind, Session target, int minutes) {
        OutputBuffer bytes = new OutputBuffer();
        bytes.writeUnsignedByte(0);
        bytes.writeUnsignedByte(kind);
        bytes.writeInt(target.getId());
        bytes.writeInt(minutes);
        bytes.writeString("Spam");
        return new InputBuffer(bytes.toByteArray());
    }
}
