package com.openrac.common.net.packets.out;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.admin.ServerNotice;

/**
 * The screens a server describes for a game's multiplayer menus, and the requests about them.
 */

public class UiPacket extends OutgoingPacket {
    /**
     * A UI opcode carrying one string: GET (the game family) or NOTICE (the line to show).
     * @param opcode The UI opcode.
     * @param text The string it carries.
     */

    public UiPacket(Opcodes.Ui opcode, String text) {
        super(Packets.UI.ordinal(), opcode.ordinal());

        writeString(text);
    }

    /**
     * @param notice Structured notice for a client advertising EXT_NOTICES.
     */

    public UiPacket(ServerNotice notice) {
        this(Opcodes.Ui.NOTICE, notice.text());
        writeUnsignedByte(notice.kind().ordinal());
        writeString(notice.action());
    }

    /**
     * DESCRIPTION: the server's revision of its screens and their JSON, empty for the game's own.
     * @param revision The description's revision.
     * @param json The description's UTF-8 JSON bytes.
     */

    public UiPacket(int revision, byte[] json) {
        super(Packets.UI.ordinal(), Opcodes.Ui.DESCRIPTION.ordinal());

        writeInt(revision);
        writeBytes(json);
    }

    /**
     * GET from a client that says which descriptions it reads.
     * @param family The game family.
     * @param schema The newest description schema it reads.
     */

    public UiPacket(String family, byte schema) {
        this(Opcodes.Ui.GET, family);

        writeUnsignedByte(schema);
    }

    /**
     * ACTION with what the player typed for it.
     * @param key The action's key.
     * @param value The value chosen.
     * @param text The text typed.
     */

    public UiPacket(String key, int value, String text) {
        this(key, value);

        writeString(text);
    }

    /**
     * ACTION: a server action the player chose, and the value it carries.
     * @param key The action's key.
     * @param value The value chosen.
     */

    public UiPacket(String key, int value) {
        super(Packets.UI.ordinal(), Opcodes.Ui.ACTION.ordinal());

        writeString(key);
        writeInt(value);
    }
}
