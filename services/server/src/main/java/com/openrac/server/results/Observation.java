package com.openrac.server.results;

import com.openrac.results.SignedResult.Score;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Cross-check mp_results.c against the actual reliable channel 5 broadcast accepted by Rac3Relay. */
public record Observation(int reason, int objective, int blue, int red, List<Score> scores) {
    public Observation {
        scores = List.copyOf(scores);
    }

    /**
     * @param body Report body.
     * @param width Number of score columns.
     * @return A decoded host observation.
     */

    public static Observation read(ByteBuffer body, int width) {
        if (body.remaining() != 10 + width * 9 || body.get() != width) throw new IllegalArgumentException("width");
        int reason = Byte.toUnsignedInt(body.get()), objective = body.getInt();
        int blue = Short.toUnsignedInt(body.getShort()), red = Short.toUnsignedInt(body.getShort());
        List<Score> scores = new ArrayList<>(width);
        for (int i = 0; i < width; i++) scores.add(Score.read(body));
        return new Observation(reason, objective, blue, red, scores);
    }

    /** Both inputs have already passed Rac3Message's exact lengths and little-endian decoding. */
    public static Observation retail(ByteBuffer packet, ByteBuffer wide) {
        List<Score> rows = new ArrayList<>();
        unpack(rows, packet, 2 + 0x20, 8);
        if (wide != null) unpack(rows, wide, 1, wide.get(0) - 8);
        return new Observation(Byte.toUnsignedInt(packet.get(2)), packet.getInt(2 + 0x1C),
                Short.toUnsignedInt(packet.getShort(2 + 0x0E)), Short.toUnsignedInt(packet.getShort(2 + 0x10)), rows);
    }

    private static void unpack(List<Score> rows, ByteBuffer data, int base, int count) {
        for (int i = 0; i < count; i++) {
            rows.add(new Score(Short.toUnsignedInt(data.getShort(base + 4 * i)), Short.toUnsignedInt(data.getShort(base + 4 * i + 2)),
                    Short.toUnsignedInt(data.getShort(base + 4 * count + 2 * i)), Byte.toUnsignedInt(data.get(base + 6 * count + i)),
                    Byte.toUnsignedInt(data.get(base + 7 * count + i)), Byte.toUnsignedInt(data.get(base + 8 * count + i))));
        }
    }
}
