package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.admin.NoticeKind;
import com.openrac.common.net.packets.model.admin.ServerNotice;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.ui.MenuFixture;

/**
 * Notices to one player, on the real pipeline.
 */

@DisplayName("Notice Controller")
class NoticeControllerTests extends MenuFixture {
    @Test
    @DisplayName("Negotiated notices retain the callback and older clients get whole characters")
    void testNoticeDelivery() {
        Client client = connect("Player");
        Session session = SessionController.get(client.id);
        ServerNotice notice = new ServerNotice(NoticeKind.WARNING, "é".repeat(256), "server:rules");
        NoticeController.send(session, notice);
        for (int i = 0; i < 2; i++) {
            InputBuffer text = client.receive(Packets.UI);
            Assertions.assertEquals(Opcodes.Ui.NOTICE.ordinal(), text.readUnsignedByte());
            Assertions.assertEquals("é".repeat(128), text.readString());
            Assertions.assertEquals(0, text.size());
        }
        session.getClient().setExtensions(CapabilityConstants.EXT_NOTICES);
        NoticeController.send(session, notice);
        InputBuffer extended = client.receive(Packets.UI);
        Assertions.assertEquals(Opcodes.Ui.NOTICE.ordinal(), extended.readUnsignedByte());
        Assertions.assertEquals(notice.text(), extended.readString());
        Assertions.assertEquals(notice.kind().ordinal(), extended.readUnsignedByte());
        Assertions.assertEquals(notice.action(), extended.readString());
        Assertions.assertEquals(0, extended.size());
    }
}
