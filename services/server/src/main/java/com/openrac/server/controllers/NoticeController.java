package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.admin.ServerNotice;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.MenuConstants;
import com.openrac.server.game.session.Session;

import java.nio.charset.StandardCharsets;

/**
 * Shows an operator's messages in the game.
 */

public final class NoticeController {
    private NoticeController() {}

    /**
     * Shows a plain message to everybody on the server.
     * @param message The message, empty for none.
     */

    public static void announce(String message) {
        // An empty line would only clear the last notice.
        if (message.isEmpty()) return;

        for (Session session : SessionController.getSessions()) session.send(new UiPacket(Opcodes.Ui.NOTICE, message));
    }

    /**
     * Shows a notice with its picture and buttons to everybody on the server.
     * @param notice The notice.
     */

    public static void announce(ServerNotice notice) {
        for (Session session : SessionController.getSessions()) send(session, notice);
    }

    /**
     * Shows a notice to one player, in as many plain messages as an older game needs.
     * @param session The player.
     * @param notice The notice.
     */

    public static void send(Session session, ServerNotice notice) {
        // Only negotiated clients read the structured trailer.
        if (session.getClient().hasExtension(CapabilityConstants.EXT_NOTICES)) {
            session.send(new UiPacket(notice));
            return;
        }

        String text = notice.text();
        int start = 0;
        int bytes = 0;

        for (int i = 0; i < text.length(); ) {
            int next = text.offsetByCodePoints(i, 1);
            int size = text.substring(i, next).getBytes(StandardCharsets.UTF_8).length;

            // The older game reads into a buffer of 257 bytes.
            if (bytes + size > MenuConstants.LEGACY_NOTICE_BYTES) {
                session.send(new UiPacket(Opcodes.Ui.NOTICE, text.substring(start, i)));
                start = i;
                bytes = 0;
            }

            bytes += size;
            i = next;
        }

        session.send(new UiPacket(Opcodes.Ui.NOTICE, text.substring(start)));
    }
}
