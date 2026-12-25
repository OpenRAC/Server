package com.openrac.server.game.room;

import com.openrac.server.game.session.Session;

/**
 * Decides which player objects a console may create and release in its own slots.
 * @param seats The seats, which hold one object each.
 * @param settings The shared settings object, whose id no player may reuse.
 * @param log The relay's log.
 */

public record PlayerObjects(SeatTable seats, SharedSettings settings, RelayLog log) {

    /**
     * Accepts the creation of a player object by the console that holds its slot.
     * @param send The send with the player object, whose ids name the sender.
     * @param slot The slot the object names.
     * @return Whether the player may be created or was already created.
     */

    public boolean create(RelaySend send, int slot) {
        int id = send.message().getNetworkInt(0);

        // The sender must hold the slot.
        if (seats.getHolder(slot) != send.sender() || id == settings.getId()) return false;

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
