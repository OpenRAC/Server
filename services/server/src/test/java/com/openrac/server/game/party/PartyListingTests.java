package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.SessionTestCase;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.game.maps.MapFiles;
import com.openrac.server.game.session.Session;

import java.util.Arrays;
import java.util.UUID;

/**
 * Checks the entry of one party in the list newer clients read.
 */

@DisplayName("Party Listing Tests")
class PartyListingTests extends SessionTestCase {
    private final String password = UUID.randomUUID().toString().substring(0, 24);

    @Test
    @DisplayName("Only negotiated listings carry the single Quick Match preference bit")
    void testQuickMatch() {
        Session host = open(), viewer = open();
        PartyController.create(host, "game", FAMILY, 1, 8);
        Party party = host.getParty();
        byte[] old = PartyListing.serialize(party, viewer, 1, 0).toByteArray();
        Assertions.assertEquals(0, viewer.getClient().getQuickMatchOffer());
        viewer.getClient().setExtensions(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_QUICK_MATCH);
        byte[] modern = PartyListing.serialize(party, viewer, 1, 0).toByteArray();
        Assertions.assertEquals(CapabilityConstants.OFFER_QUICK_MATCH, viewer.getClient().getQuickMatchOffer());
        Assertions.assertEquals(old.length, modern.length);
        int changed = 0;
        for (int i = 0; i < old.length; i++) {
            // The rest of the row stays as it was.
            if (old[i] == modern[i]) continue;

            Assertions.assertEquals(RoomConstants.LIST_SUITS, modern[i] ^ old[i]);
            changed++;
        }
        Assertions.assertEquals(1, changed);
    }

    @Test
    @DisplayName("Only a viewer with an offer reads the room's map at the end of the row")
    void testCustomMap() {
        Session host = open(), viewer = open(), old = open();
        PartyController.create(host, "game", FAMILY, 1, 8);
        Party party = host.getParty();
        byte[] before = PartyListing.serialize(party, viewer, 1, 0).toByteArray();

        // The bit alone changes nothing on a server without the option.
        viewer.getClient().setExtensions(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_MAPS);
        Assertions.assertArrayEquals(before, PartyListing.serialize(party, viewer, 1, 0).toByteArray());

        viewer.getClient().getMaps().open();
        byte[] disc = PartyListing.serialize(party, viewer, 1, 0).toByteArray();
        Assertions.assertArrayEquals(Arrays.copyOf(before, before.length + 2), disc);

        party.getSettings().getMap().setMap(MapFiles.createMap(0x1234, 41, "Docks", 16));
        byte[] custom = PartyListing.serialize(party, viewer, 1, 0).toByteArray();
        Assertions.assertEquals(disc.length, custom.length);
        Assertions.assertEquals(0x12, custom[custom.length - 2]);
        Assertions.assertEquals(0x34, custom[custom.length - 1]);
        Assertions.assertArrayEquals(before, PartyListing.serialize(party, old, 1, 0).toByteArray());
    }

    @Test
    @DisplayName("Locked listing and find")
    void testLocked() {
        Session host = open(), viewer = open();
        ReservationController.open(host, "private", FAMILY, 1, 2, PartyPolicy.open.lock(password));
        Party party = host.getParty();
        Assertions.assertNotNull(AdmissionRules.check(party, viewer, viewer.getPlayers(), AdmissionStage.ASKING));
        ReservationController.request(viewer, FAMILY, 1, "", 0, "");
        Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND.ordinal(), read(viewer).readUnsignedByte());
        InputBuffer row = new InputBuffer(PartyListing.serialize(party, viewer, 2, Clock.now()).toByteArray());
        Assertions.assertEquals(party.getCode(), row.readString());
        row.readString();
        Assertions.assertEquals(1, row.readUnsignedByte());
        Assertions.assertEquals(2, row.readUnsignedByte());
        Assertions.assertEquals("private", row.readString());
        Assertions.assertEquals(0, row.readUnsignedShort());
        Assertions.assertEquals(party.getSettings().getRevision(), row.readInt());
        Assertions.assertEquals(RoomConstants.LIST_LOCKED | RoomConstants.LIST_FULL, row.readUnsignedByte());
        Assertions.assertEquals(10, row.size());
        Session plain = open();
        ReservationController.request(plain, FAMILY, 1, party.getCode(), party.getSettings().getRevision(), password);
        Assertions.assertEquals(Opcodes.Error.SECURE_ONLY.ordinal(), read(plain).readUnsignedByte());
    }
}
