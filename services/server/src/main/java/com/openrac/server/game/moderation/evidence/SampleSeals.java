package com.openrac.server.game.moderation.evidence;

import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.server.game.moderation.evidence.MovementTrace.Movement;
import com.openrac.server.net.packets.model.PacketFields;
import com.openrac.server.system.constants.ModerationConstants;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a player's game saw of the others, sealed second by second before there is a report. A sample
 * shows the reporter's own simulation, so only one sealed in time, next to a movement the server
 * relayed, counts as evidence.
 */

public final class SampleSeals {
    private final ArrayDeque<Seal> seals = new ArrayDeque<>();

    /**
     * Seals a sample the player's game took just now.
     * @param generation The running match.
     * @param subject The session it shows.
     * @param slot That player's game slot.
     * @param sample The sample without its age.
     * @param movement The movement the server relayed at the same time.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public synchronized void add(int generation, int subject, int slot, byte[] sample, Movement movement, long now) {
        expire(now);

        // Two minutes of a full room always fit.
        if (seals.size() >= ModerationConstants.MAX_SAMPLES) seals.removeFirst();

        seals.add(new Seal(now, generation, subject, slot, MovementTrace.digest(sample), movement));
    }

    /**
     * Forgets seals past their window. The movement one belongs to may be two seconds older.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public synchronized void expire(long now) {
        while (!seals.isEmpty() && now - seals.getFirst().time() >= ModerationConstants.SAMPLE_WINDOW_MS) seals.removeFirst();
    }

    /**
     * Picks the samples of a report that were sealed in time and show a movement the server relayed.
     * @param generation The match it is about.
     * @param subject The session it is about.
     * @param slot That player's game slot.
     * @param rows The samples, oldest first.
     * @param movements What the server relayed of the player.
     * @param now Elapsed milliseconds from Clock.now().
     * @return The rows that hold up, in Base64.
     */

    public synchronized String verify(int generation, int subject, int slot, byte[] rows, List<Movement> movements, long now) {
        ByteBuffer accepted = ByteBuffer.allocate(rows.length);
        Set<Seal> used = new HashSet<>();
        int previous = ModerationConstants.MAX_SAMPLE_AGE_MS + 1;

        for (int offset = 0; offset < rows.length; offset += EvidenceConstants.ROW_BYTES) {
            byte[] row = Arrays.copyOfRange(rows, offset, offset + EvidenceConstants.ROW_BYTES);
            int age = readAge(row, previous);
            Seal seal = findSeal(generation, subject, slot, row, now - age, used);

            previous = age;

            // The server never saw this one, or saw nothing next to it.
            if (seal == null || !isBacked(seal, now - age, movements)) continue;

            used.add(seal);
            accepted.put(row);
        }

        return Base64.getEncoder().encodeToString(Arrays.copyOf(accepted.array(), accepted.position()));
    }

    /**
     * Checks a row's fields, which only a broken or altered game sends out of range.
     * @param row The sample.
     * @param previous The age of the row before it.
     * @return Its age in milliseconds.
     */

    private static int readAge(byte[] row, int previous) {
        int age = Short.toUnsignedInt(ByteBuffer.wrap(row).getShort());
        int vehicle = Byte.toUnsignedInt(row[ModerationConstants.SAMPLE_VEHICLE_OFFSET]);

        PacketFields.require(age < previous && (vehicle <= 3 || vehicle == 255));
        PacketFields.require(Byte.toUnsignedInt(row[ModerationConstants.SAMPLE_WEAPON_OFFSET]) <= 15);
        PacketFields.require(Byte.toUnsignedInt(row[ModerationConstants.SAMPLE_CHECKS_OFFSET]) < 64);
        PacketFields.require(Byte.toUnsignedInt(row[ModerationConstants.SAMPLE_DAMAGE_WEAPON_OFFSET]) <= 15);

        return age;
    }

    /**
     * Finds the seal of a sample.
     * @param generation The match it is about.
     * @param subject The session it shows.
     * @param slot That player's game slot.
     * @param row The sample with its age.
     * @param time When it was taken, in elapsed milliseconds.
     * @param used The seals other rows already took.
     * @return The first that fits, or null.
     */

    private Seal findSeal(int generation, int subject, int slot, byte[] row, long time, Set<Seal> used) {
        String digest = MovementTrace.digest(Arrays.copyOfRange(row, Short.BYTES, row.length));

        return seals.stream()
                .filter(seal -> seal.generation() == generation && seal.subject() == subject && seal.slot() == slot)
                .filter(seal -> isNear(seal.time(), time) && digest.equals(seal.digest()) && !used.contains(seal))
                .findFirst()
                .orElse(null);
    }

    /**
     * @param seal A sample's seal.
     * @param time When the sample was taken, in elapsed milliseconds.
     * @param movements What the server relayed of the player.
     * @return Whether the movement it was sealed with is one of them, from the same moment.
     */

    private static boolean isBacked(Seal seal, long time, List<Movement> movements) {
        return isNear(seal.movement().time(), time) && movements.contains(seal.movement());
    }

    /**
     * @param first A time in elapsed milliseconds.
     * @param second Another one.
     * @return Whether they are the same moment, give or take the network.
     */

    private static boolean isNear(long first, long second) {
        return Math.abs(first - second) <= ModerationConstants.SAMPLE_TOLERANCE_MS;
    }

    /**
     * One sealed sample, paired with the movement of the same moment.
     * @param time When it was sealed, in elapsed milliseconds.
     * @param generation The match.
     * @param subject The session it shows.
     * @param slot That player's game slot.
     * @param digest A digest of the sample.
     * @param movement The movement the server relayed.
     */

    private record Seal(long time, int generation, int subject, int slot, String digest, Movement movement) {}
}
