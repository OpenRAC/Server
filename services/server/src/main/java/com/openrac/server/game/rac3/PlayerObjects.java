package com.openrac.server.game.rac3;

import com.openrac.server.game.rac3.layout.PlayerNumber;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.Rac3Constants;

/**
 * Decides which player objects a console may create and release in its own slots.
 * @param seats The seats, which hold one object each.
 * @param settings The shared settings object, whose id no player may reuse.
 * @param log The relay's log.
 */

record PlayerObjects(SeatTable seats, GameSettings settings, RelayLog log) {

    /**
     * Accepts the creation of a player object by the console that holds its slot.
     * @param send The send with the player object.
     * @return Whether the player may be created or was already created.
     */

    boolean create(RelaySend send) {
        Rac3Message message = send.message();
        int slot = message.getInt(Rac3Constants.PLAYER_SLOT_OFFSET);
        int id = message.getNetworkInt(0);
        int client = send.client();

        // The sender must hold the slot.
        if (seats.getHolder(slot) != send.sender() || id == settings.getId()) return false;

        int uid = message.getInt(Rac3Constants.PLAYER_UID_OFFSET);

        // The object id and the player's UID both name the client, and the UID the player marker 0.
        if (id >>> 16 != client || (uid >>> 24 & 15) != 0 || PlayerNumber.getCreator(uid, seats.getSize()) != client) return false;
        // A resend of the same player stays accepted.
        if (seats.getPlayer(slot) == id) return true;
        // One player per slot, and one slot per id.
        if (seats.getPlayer(slot) != 0 || seats.hasPlayer(id)) return false;

        seats.addPlayer(slot, id);
        log.logObject("create", send.sender(), id, slot);

        return true;
    }

    /**
     * Releases a player object, if the sender owns it.
     * @param id The object id.
     * @param sender The member who sent the release.
     * @return Whether the sender owned the object.
     */

    boolean release(int id, Session sender) {
        int slot = seats.removePlayer(id, sender);

        // Another console's player, or one released twice.
        if (slot < 0) return false;

        log.logObject("destroy", sender, id, slot);

        return true;
    }
}
