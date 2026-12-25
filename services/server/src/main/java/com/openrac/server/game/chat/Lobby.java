package com.openrac.server.game.chat;

import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ChatConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The public rooms of one game, numbered as its players see them. Players of different games
 * cannot play together, so they do not wait in the same rooms either. Only touched under the
 * membership lock.
 */

public final class Lobby {
    private final List<LobbyRoom> rooms;
    private final Map<String, Integer> preferred = new LinkedHashMap<>(); // Each player's last room, by contact key.

    /**
     * @param names The rooms the operator wants, separated by commas.
     */

    public Lobby(String names) {
        rooms = LobbyRoom.parse(names);
    }

    /**
     * Finds the room a player goes to: the one it was last in, else the first with a place.
     * @param session The session.
     * @return The room, or null when none has a place.
     */

    public LobbyRoom findRoom(Session session) {
        // Older clients cannot select or identify a different public audience.
        if (!session.getClient().hasRooms()) return rooms.getFirst().isFull() ? null : rooms.getFirst();

        LobbyRoom own = rooms.get(preferred.getOrDefault(session.getContactKey(), session.getSocial().getLastRoom()));

        // Everybody goes back to where they were.
        if (!own.isFull()) return own;

        // Else the first with a free place.
        for (LobbyRoom room : rooms) if (!room.isFull()) return room;

        return null;
    }

    /**
     * Opens another room once every other is full.
     * @return The room, or null when there are as many as a list can hold.
     */

    public LobbyRoom addRoom() {
        // The list of rooms has to fit one packet.
        if (rooms.size() >= ChatConstants.MAX_ROOMS) return null;

        LobbyRoom room = new LobbyRoom(rooms.size(), ChatConstants.EXTRA_ROOM + (rooms.size() + 1));

        rooms.add(room);

        return room;
    }

    /**
     * Keeps a player's room for its next visit.
     * @param contactKey The player's contact key, empty for one that cannot be known again.
     * @param room The room's number.
     */

    public void remember(String contactKey, int room) {
        // Nothing tells the player from the next one.
        if (contactKey.isEmpty()) return;

        preferred.put(contactKey, room);

        // The longest known player makes room for the newest.
        if (preferred.size() > ChatConstants.MAX_PREFERRED_ROOMS) preferred.remove(preferred.keySet().iterator().next());
    }

    /**
     * @param id A room's number, as a player names it.
     * @return The room, or null when there is none.
     */

    public LobbyRoom getRoom(int id) {
        return id >= 0 && id < rooms.size() ? rooms.get(id) : null;
    }

    /**
     * @return The rooms in the order of their numbers.
     */

    public List<LobbyRoom> getRooms() {
        return rooms;
    }
}
