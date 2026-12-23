package com.openrac.server.game.chat;

import com.openrac.server.game.session.Session;
import com.openrac.server.game.voice.VoiceRouter;
import com.openrac.server.system.constants.ChatConstants;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * One public room: who is in it, the last lines said there and its voice audience. Its number
 * stays the same for as long as the server runs. Only touched under the membership lock.
 */

public final class LobbyRoom {
    private final int id;
    private final String name;

    private final VoiceRouter voice = new VoiceRouter();
    private final List<Session> members = new ArrayList<>();
    private final ArrayDeque<LobbyLine> lines = new ArrayDeque<>();
    private int announced; // The member count the players were last told.

    /**
     * @param id The room's number.
     * @param name The name players see.
     */

    public LobbyRoom(int id, String name) {
        this.id = id;
        this.name = name;
    }

    /**
     * Reads the operator's rooms, skipping names no menu could show.
     * @param names The names, separated by commas.
     * @return The rooms, at least one.
     */

    public static List<LobbyRoom> parse(String names) {
        List<LobbyRoom> rooms = new ArrayList<>();

        for (String raw : names.split(",")) {
            String name = raw.strip();

            // A name twice in the list would look like one room.
            if (!isValid(name) || rooms.stream().anyMatch(room -> room.name.equalsIgnoreCase(name))) continue;

            rooms.add(new LobbyRoom(rooms.size(), name));

            // The list of rooms has to fit one packet.
            if (rooms.size() == ChatConstants.MAX_ROOMS) break;
        }

        // Players have to be somewhere.
        if (rooms.isEmpty()) rooms.add(new LobbyRoom(0, ChatConstants.FALLBACK_ROOM));

        return rooms;
    }

    /**
     * Keeps a line for those who come in later, dropping the oldest of a full room.
     * @param line The line.
     */

    public void add(LobbyLine line) {
        // Only the last few are worth repeating.
        if (lines.size() == ChatConstants.MAX_ROOM_LINES) lines.removeFirst();

        lines.addLast(line);
    }

    /**
     * Forgets the lines that are too old to repeat.
     * @param now The wall clock time in milliseconds.
     */

    public void expire(long now) {
        // Lines are kept in the order they were said.
        while (!lines.isEmpty() && now - lines.getFirst().evidence().time() >= ChatConstants.ROOM_LINE_MILLIS) lines.removeFirst();
    }

    /**
     * Notes that the players are told the member count.
     * @return Whether it changed since they last were.
     */

    public boolean announce() {
        // A room nobody entered or left needs no word.
        if (announced == members.size()) return false;

        announced = members.size();

        return true;
    }

    /**
     * @param name A room's name.
     * @return Whether a menu can show it.
     */

    private static boolean isValid(String name) {
        return !name.isEmpty() && name.getBytes(StandardCharsets.UTF_8).length <= ChatConstants.MAX_ROOM_NAME_BYTES
                && name.codePoints().noneMatch(Character::isISOControl);
    }

    /**
     * @return Whether no more players fit in.
     */

    public boolean isFull() {
        return members.size() >= ChatConstants.MAX_ROOM_MEMBERS;
    }

    /**
     * @return The room's number.
     */

    public int getId() {
        return id;
    }

    /**
     * @return The name players see.
     */

    public String getName() {
        return name;
    }

    /**
     * @return The players in the room, in the order they came, which only the controller changes.
     */

    public List<Session> getMembers() {
        return members;
    }

    /**
     * @return The last lines said, oldest first.
     */

    public ArrayDeque<LobbyLine> getLines() {
        return lines;
    }

    /**
     * @return The room's voice audience.
     */

    public VoiceRouter getVoice() {
        return voice;
    }
}
