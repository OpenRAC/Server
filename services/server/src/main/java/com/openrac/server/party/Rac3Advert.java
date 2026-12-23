package com.openrac.server.party;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** The v1 settings words are little endian even on an otherwise big endian connection. */

final class Rac3Advert {
    private Rac3Advert() {}

    /** The channel is unrelated to the map. Option 16 is the one-based selection in GenericField3. */

    static int limit(byte[] bytes, int ceiling) {
        if (bytes.length < 361 || bytes.length > 512 || bytes[0] != 1) return 0;
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int min = b.getInt(1), max = b.getInt(5), channel = b.getInt(9), rules = b.getInt(17);
        int packed = b.getInt(29), status = b.getInt(33);
        int map = packed >>> 3 & 31, mode = packed >>> 11 & 3;
        if (min < 0 || min > max || max < 1 || max > 24 || min > ceiling || channel < 0 || rules < 0 || rules > 2
                || map < 1 || map > 16 || mode > 2 || status < 0 || status > 3) return 0;
        int end = 41;
        while (end < 105 && bytes[end] != 0) end++;
        if (end == 105) return 0;
        if (bytes.length > 361) {
            int rows = Byte.toUnsignedInt(bytes[361]);
            if (rows > 8 || bytes.length != 362 + rows * 18) return 0;
        }
        return Math.min(ceiling, max);
    }
}
