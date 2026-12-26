package com.openrac.server.game.rac4;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A room of Deadlocked with one player on each console, and the messages its consoles send. Player
 * and client numbers are the same.
 */

public final class ArenaRoom implements AutoCloseable {
    public static final String FAMILY = "rac4-60-1";

    private static final int SLOTS = 10;
    private static final int WIDE_SLOTS = 24;
    private static final int SETTINGS = 1 + 16 + 0x1C4;
    private static final int WIDE_SETTINGS = 1 + 4 + 40 * 14;
    private static final int RULES = 0x58;

    private final List<Session> members;
    private final Party party;
    private final Rac4Relay relay;

    /**
     * @param width The room's slots.
     * @param players How many consoles are in it.
     */

    ArenaRoom(int width, int players) {
        this(width, createSessions(players));
    }

    /**
     * @param width The room's slots.
     * @param members The consoles in it, the host first.
     */

    public ArenaRoom(int width, List<Session> members) {
        this.members = members;

        for (Session member : members) member.getClient().play("rac4-online-1");

        party = new Party("ARENA", members.getFirst(), "", FAMILY, width);

        for (Session member : members.subList(1, members.size())) {
            party.add(member);
            party.admit(member);
        }

        relay = (Rac4Relay) party.getRelay().getRules();
    }

    /**
     * @param players How many.
     * @return As many new sessions.
     */

    private static List<Session> createSessions(int players) {
        List<Session> sessions = new ArrayList<>();

        for (int i = 0; i < players; i++) sessions.add(new Session(new EmbeddedChannel(), "player" + i, false, true, true));

        return sessions;
    }

    /**
     * Releases the embedded channels.
     */

    @Override
    public void close() {
        for (Session member : members) ((EmbeddedChannel) member.getChannel()).finishAndReleaseAll();
    }

    /**
     * @param map The map.
     * @param mode The game mode.
     * @param clients The client in each seat, -1 for an empty one. Seats past them are empty.
     * @return The settings, which the first console made. Even and odd seats are two teams.
     */

    public static byte[] createSettings(int map, int mode, int... clients) {
        ByteBuffer settings = ByteBuffer.allocate(SETTINGS).put((byte) RelayKind.OBJECT.ordinal()).putInt(1 << 16).putInt(1).putInt(0).putInt(0);

        settings.order(ByteOrder.LITTLE_ENDIAN).putShort(17 + 0x1A4, (short) map).put(17 + 0x1A6, (byte) clients.length).put(17 + 0x1A9, (byte) mode);

        for (int i = 0; i < SLOTS; i++) {
            int client = i < clients.length ? clients[i] : -1;

            settings.put(17 + 0x104 + i, (byte) client).put(17 + 0xFA + i, (byte) (client < 0 ? -1 : i % 2));
        }

        return settings.array();
    }

    /**
     * @param clients The client in each seat of the room, the first ten included.
     * @return The half with the slots past ten, which goes ahead of the settings.
     */

    public static byte[] createWideSettings(int... clients) {
        byte[] settings = new byte[WIDE_SETTINGS];

        settings[0] = (byte) RelayKind.OBJECT_WIDE.ordinal();
        settings[2] = 1;

        for (int i = SLOTS; i < WIDE_SLOTS; i++) {
            int client = i < clients.length ? clients[i] : -1;

            settings[5 + 26 * 14 + i - SLOTS] = (byte) client;
            settings[5 + 25 * 14 + i - SLOTS] = (byte) (client < 0 ? -1 : i % 2);
        }

        return settings;
    }

    /**
     * @param channel The game's channel.
     * @param size The size of its message.
     * @return An empty reliable packet. Its message starts at the fifth byte.
     */

    public static ByteBuffer createPacket(int channel, int size) {
        return ByteBuffer.allocate(4 + size).order(ByteOrder.LITTLE_ENDIAN).put(0, (byte) RelayKind.TYPED.ordinal()).put(1, (byte) 0x40)
                .put(2, (byte) 2).put(3, (byte) channel);
    }

    /**
     * @param teams Whether a deathmatch has teams.
     * @param limit The frag limit.
     * @return The host's packet of rules.
     */

    public static byte[] createRules(boolean teams, int limit) {
        return createPacket(23, RULES).put(4 + 0x22, (byte) (teams ? 1 : 0)).put(4 + 0x19, (byte) limit).array();
    }

    /**
     * Tries a message of a console.
     * @param sender Its number in the room.
     * @param target The addressed console, or -1 for everybody.
     * @param data The message.
     * @return Whether the room takes it.
     */

    public boolean send(int sender, int target, byte[] data) {
        return relay.accept(members.get(sender), target < 0 ? 0 : members.get(target).getId(), data);
    }

    /**
     * Publishes the settings with everybody in the slot of its number.
     * @param map The map.
     * @param mode The game mode.
     */

    public void seat(int map, int mode) {
        int[] clients = members.stream().mapToInt(party::getSlot).toArray();

        // The slots past ten go first.
        if (party.getSize() > SLOTS) Assertions.assertTrue(send(0, -1, createWideSettings(clients)));

        Assertions.assertTrue(send(0, -1, createSettings(map, mode, Arrays.copyOf(clients, Math.min(SLOTS, clients.length)))));
    }

    /**
     * @return The party.
     */

    public Party getParty() {
        return party;
    }

    /**
     * @return Its relay.
     */

    Rac4Relay getRelay() {
        return relay;
    }

    /**
     * @param client A console's number.
     * @return Its session.
     */

    Session getMember(int client) {
        return members.get(client);
    }
}
