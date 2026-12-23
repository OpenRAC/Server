package com.openrac.server.game.rac3;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.server.SessionTestCase;
import com.openrac.server.controllers.ListingController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Checks how many players an advert says its game holds, and what a broken one does to joining.
 */

@DisplayName("Rac3 Advert Tests")
class Rac3AdvertTests extends SessionTestCase {
    @Test
    @DisplayName("Adverts cannot exceed the negotiated capacity or select an unknown map")
    void testLimit() {
        ByteBuffer settings = ByteBuffer.allocate(362).order(ByteOrder.LITTLE_ENDIAN);
        settings.put(0, (byte) 1).putInt(1, 1).putInt(5, 4).putInt(9, 2).putInt(29, 1 << 3);
        byte[] wire = settings.array();
        Assertions.assertEquals(4, Rac3Advert.limit(wire, 8));
        Assertions.assertEquals(2, Rac3Advert.limit(wire, 2));
        for (int length = 0; length < 361; length++)
            Assertions.assertEquals(0, Rac3Advert.limit(Arrays.copyOf(wire, length), 8));
        for (int packed : new int[]{0, 17 << 3, 1 << 3 | 3 << 11}) {
            settings.putInt(29, packed);
            Assertions.assertEquals(0, Rac3Advert.limit(wire, 8));
        }
        settings.putInt(29, 16 << 3 | 2 << 11);
        Assertions.assertEquals(4, Rac3Advert.limit(wire, 8));
        settings.put(361, (byte) 1);
        Assertions.assertEquals(0, Rac3Advert.limit(wire, 8));
        Session host = open(), guest = open();
        PartyController.create(host, "game", FAMILY, 1, 8);
        Party party = host.getParty();
        ListingController.setAdvert(host, wire);
        Assertions.assertNotNull(AdmissionRules.check(party, guest, 1, AdmissionStage.ASKING));
        settings.put(361, (byte) 0);
        ListingController.setAdvert(host, wire);
        Assertions.assertNotNull(AdmissionRules.check(party, guest, 4, AdmissionStage.ASKING));
        Assertions.assertNull(AdmissionRules.check(party, guest, 3, AdmissionStage.ASKING));
    }
}
