package com.openrac.server.game.room;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.MessageConstants;

import java.util.HexFormat;

/** Writes one relay's object events and refused sends to the verbose log. */

final class RelayLog {

    private final Party party;

    private int generation; // Counts the stagings.

    /**
     * Creates the log of a party's relay.
     * @param party The party the relay serves.
     */

    RelayLog(Party party) {
        this.party = party;
    }

    /**
     * Starts counting the next staging.
     */

    void startGeneration() {
        generation++;
    }

    /**
     * Logs an object event.
     * @param event Either create or destroy.
     * @param sender The member who caused it.
     * @param id The object id.
     * @param slot The player slot, or -1 for the settings object.
     */

    void logObject(String event, Session sender, int id, int slot) {
        // Skip building the message unless verbose logging is on.
        if (!Log.isVerbose()) return;

        Log.verbose("Relay object " + event + " party=" + party.getCode() + " generation=" + generation
                + " session=" + sender.getId() + " client=" + party.getSlot(sender) + " slot=" + slot + " id=" + id + ".");
    }

    /**
     * Logs a refused send with its bytes.
     * @param send The send.
     * @param map The map the settings name.
     */

    void logRefusal(RelaySend send, int map) {
        // Dump the bytes to tell refusals from missed legitimate traffic.
        if (!Log.isVerbose()) return;

        byte[] data = send.data();
        RelayKind kind = data.length == 0 ? null : RelayKind.get(data[0]);
        // Room packets are many and small, objects few and large.
        boolean small = data.length == 0 || kind == RelayKind.ROOM_PACKET || kind == RelayKind.TYPED;
        int limit = small ? MessageConstants.LOGGED_PACKET_BYTES : MessageConstants.LOGGED_OBJECT_BYTES;

        Log.verbose("Relay refused party=" + party.getCode() + " session=" + send.sender().getId() + " client=" + send.client() + " host=" + send.host()
                + " target=" + send.target() + " map=" + map + " state=" + party.getState()
                + " data=" + HexFormat.of().formatHex(data, 0, Math.min(data.length, limit)) + ".");
    }
}
