package com.openrac.server.net;

import com.openrac.common.net.packets.model.relay.RoomChannel;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

/**
 * What a player sends while it plays, over and over: movement recorded from the game, or made up
 * with the game's sizes and rates.
 * @param steps The messages, oldest first.
 * @param length Nanoseconds until it starts again, a whole number of movement packets.
 * @param ticks How many ticks it holds.
 */

record LoadScript(List<LoadStep> steps, long length, int ticks) {
    static final long TICK = 1_000_000_000L / 60;
    private static final int PACKET_TICKS = 4;
    private static final int HEADER = 32; // A movement message ahead of its buttons.
    private static final int NUMBER = 0x16; // In a movement message.
    private static final int FLAGS = 0x17;
    private static final int PART = 0x08; // In its flags: only the first ticks are real.
    private static final int VIEW = 0x0C;
    private static final int STATE = 17; // Bytes of the angles and the place at the end.
    private static final int SMALL_ROOM = 8; // The game sends every tick only up to here.

    /**
     * Reads a recording: a line for every message, with the milliseconds since the start, the
     * channel and the message in hexadecimal.
     * @param file The recording.
     * @return The script.
     * @throws IOException If it cannot be read.
     */

    static LoadScript read(Path file) throws IOException {
        List<LoadStep> steps = new ArrayList<>();
        int packet = -1;
        int number = -1;

        for (String line : Files.readAllLines(file)) {
            // A recording may say where it comes from.
            if (line.isBlank() || line.startsWith("#")) continue;

            String[] parts = line.trim().split("\\s+");
            byte[] body = HexFormat.of().parseHex(parts[2]);
            long time = (long) (Double.parseDouble(parts[0]) * 1e6);
            int channel = Integer.parseInt(parts[1]);

            // Events have no ticks.
            if (channel != RoomChannel.PLAYER_STATE_STREAM.ordinal()) {
                steps.add(new LoadStep(time, channel, body, -1, 0));
                continue;
            }

            // Parts have the number of the packet they belong to.
            if (Byte.toUnsignedInt(body[NUMBER]) != number) packet++;

            number = Byte.toUnsignedInt(body[NUMBER]);
            steps.add(new LoadStep(time, channel, body, packet * PACKET_TICKS, getTicks(body[FLAGS])));
        }

        int ticks = (packet + 1) * PACKET_TICKS;

        return new LoadScript(steps, Math.max(ticks * TICK, steps.getLast().time() + TICK), ticks);
    }

    /**
     * Makes up movement: a whole packet every four ticks and the parts between, with a state at the
     * end of each fourth packet, two shots a second and a hit now and then.
     * @param seconds How long it is.
     * @param players Players in the room.
     * @param random The random numbers.
     * @return The script.
     */

    static LoadScript create(int seconds, int players, Random random) {
        List<LoadStep> steps = new ArrayList<>();
        int ticks = seconds * 60;

        for (int tick = 0; tick < ticks; tick++) {
            int filled = tick % PACKET_TICKS + 1;

            // In a larger room the game leaves every other tick out.
            if (filled % 2 == 0 || players <= SMALL_ROOM)
                steps.add(new LoadStep(tick * TICK, RoomChannel.PLAYER_STATE_STREAM.ordinal(), move(tick, filled, random), tick + 1 - filled, filled));

            // About two shots a second.
            if (random.nextInt(30) == 0) steps.add(new LoadStep(tick * TICK, RoomChannel.WEAPON_FIRE.ordinal(), shoot(random), -1, 0));
            // Some of them hit.
            if (random.nextInt(90) == 0) steps.add(new LoadStep(tick * TICK, RoomChannel.DAMAGE_EVENT.ordinal(), fill(32, random), -1, 0));
        }

        return new LoadScript(steps, ticks * TICK, ticks);
    }

    /**
     * Makes a movement message with a pressed button or stick in most ticks.
     * @param tick The newest tick in it.
     * @param filled How many ticks it holds.
     * @param random The random numbers.
     * @return The message.
     */

    private static byte[] move(int tick, int filled, Random random) {
        int changed = random.nextInt(1 << filled);
        int bits = 0;
        byte[] buttons = new byte[8];

        // Each changed tick has a nibble and the bit that ends it.
        for (int i = Integer.bitCount(changed); i > 0; i--) {
            buttons[(bits + 4) / 8] |= (byte) (128 >> (bits + 4) % 8);
            bits += 5;
        }

        // Whole packets have other bits there than parts.
        int size = switch (filled) {
            case 1 -> PART | 0x40;
            case 2 -> PART;
            case 3 -> PART | 0x80;
            default -> 0;
        };
        boolean state = tick % 16 == 15;
        int end = HEADER + (bits + 7) / 8;
        byte[] body = fill(end + (state ? STATE : 0), random);

        System.arraycopy(buttons, 0, body, HEADER, end - HEADER);
        body[NUMBER] = (byte) (tick / PACKET_TICKS);

        // The place has to be a real one.
        if (state) for (int i = 0; i < 3; i++) ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).putFloat(end + 5 + i * Float.BYTES, 100 + i);

        // A part has no room for the bits of ticks it lacks.
        body[FLAGS] = (byte) (size | changed << 4 | (state ? 1 : 0));

        return body;
    }

    /**
     * @param random The random numbers.
     * @return A shot with some weapon.
     */

    private static byte[] shoot(Random random) {
        byte[] body = fill(36, random);

        ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).putShort(0, (short) random.nextInt(9)).putShort(2, (short) 0);

        return body;
    }

    /**
     * @param size The message's size.
     * @param random The random numbers.
     * @return A message of small real numbers, as places and speeds are.
     */

    private static byte[] fill(int size, Random random) {
        ByteBuffer body = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);

        while (body.remaining() >= Float.BYTES) body.putFloat(random.nextFloat() * 500);

        return body.array();
    }

    /**
     * @param flags A movement message's flags.
     * @return How many ticks it holds.
     */

    private static int getTicks(int flags) {
        // The other views are of whole packets.
        if ((flags & VIEW) != PART) return PACKET_TICKS;

        return switch (flags & 0xC0) {
            case 0 -> 2;
            case 0x40 -> 1;
            default -> 3;
        };
    }
}
