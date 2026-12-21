package com.openrac.server.party;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * One complete Up Your Arsenal send, excluding its kind and optional send flags. The envelope is
 * big endian, the original console data is little endian. Inspect without moving any cursor.
 */

record Rac3Message(int kind, ByteBuffer body) {
    static Rac3Message decode(byte[] data, int width) {
        if (data.length == 0 || width < 1 || width > 24) return null;

        int kind = data[0] & 255;
        int at = 1;

        if (kind == 10) {
            if (data.length < 2 || (data[1] & 0x2F) != 0) return null;

            kind = 1;
            at++;
        }

        Rac3Message message = new Rac3Message(kind, ByteBuffer.wrap(data, at, data.length - at).slice().order(ByteOrder.LITTLE_ENDIAN));
        return message.valid(width) ? message : null;
    }

    int size() {
        return body.limit();
    }

    int u(int at) {
        return Byte.toUnsignedInt(body.get(at));
    }

    int half(int at) {
        return Short.toUnsignedInt(body.getShort(at));
    }

    int word(int at) {
        return body.getInt(at);
    }

    int network(int at) {
        return Integer.reverseBytes(word(at));
    }

    boolean terminated(int at, int length) {
        for (int i = 0; i < length; i++) if (u(at + i) == 0) return true;

        return false;
    }

    private boolean finite(int at, int count) {
        for (int i = 0; i < count; i++) if (!Float.isFinite(body.getFloat(at + 4 * i))) return false;

        return true;
    }

    private boolean valid(int width) {
        int n = size();

        return switch (kind) {
            case 1 -> n >= 2 && u(0) == 2 && application(width);
            case 2 -> object(width);
            case 3 -> n == 4 && network(0) > 0;
            case 4 -> (n == 740 || n == 744) && network(0) > 0;
            case 5 -> n >= 1 && u(0) > 8 && u(0) <= 24 && n == 1 + 9 * (u(0) - 8);
            case 6 -> state(width);
            case 7 -> (n == 8 || n == 37) && u(0) == 1 && u(1) < 2 && half(2) < 24 && half(4) < 22
                    && (half(6) == 0 || half(6) == 6)
                    && (n == 8 || u(8) > 0 && u(8) <= 15 && word(9) != 0 && terminated(13, 16) && terminated(29, 5));
            case 8 -> n == 0;
            case 9 -> n == 0 || n == 1 && u(0) == 1;
            default -> false;
        };
    }

    private boolean object(int width) {
        int n = size();

        if (n != 160 && n != 436 && n != 440 && n != 444) return false;
        if (network(0) <= 0 || network(12) < 0 || network(12) >= width) return false;

        int owner = network(8);

        if (n == 160) return network(4) == 0 && owner == network(12) && word(100) >= 0 && word(100) < width
                && finite(16, 3) && finite(32, 3);

        return network(4) == 1 && (owner == network(12) || owner == -1)
                && half(396) >= 40 && half(396) <= 55 && word(400) >= 0 && word(400) < 3
                && word(392) >= 0 && word(392) <= width;
    }

    private boolean state(int width) {
        if (size() < 3 || u(0) != 1 || u(1) < 1 || u(1) > 24 || u(2) > u(1) || u(2) > width) return false;
        if (size() != 3 + 30 * u(2) && size() != 3 + 38 * u(2)) return false;

        int[] seen = new int[2];

        for (int i = 0; i < u(2); i++) {
            int at = 3 + 30 * i;
            int client = u(at) & 127;
            int local = u(at) >> 7;

            if (client >= width || client >= u(1) || (seen[local] & 1 << client) != 0 || u(at + 1) > 1
                    || half(at + 2) >= 24 || half(at + 4) >= 22 || !terminated(at + 6, 5) || !terminated(at + 14, 16)) return false;

            seen[local] |= 1 << client;
        }

        return (seen[1] & ~seen[0]) == 0;
    }

    private boolean application(int width) {
        int n = size() - 2;

        return switch (u(1)) {
            case 0 -> n == 28 && u(2) < width && finite(6, 6);
            case 1 -> n == 32 && finite(2, 3);
            case 2 -> n == 3 && u(3) >= 1 && u(3) <= 4;
            case 3 -> n == 36 && (u(33) & 15) == 3 && finite(2, 6);
            // The killer is a player, -1, or -10..-7 for a unit class (func_L39_0066F558).
            case 4 -> n == 12 && (u(2) < width || u(2) == 255 || u(2) >= 0xF6 && u(2) <= 0xF9) && u(4) < width && u(6) < 16;
            case 5 -> n == 104 && (u(14) < 8 || u(14) >= 128 && u(14) <= 130);
            case 7 -> unit(n, width);
            case 9 -> pad(n);
            case 10 -> n == 32 && u(2) < width && finite(6, 6);
            case 11 -> n == 8 && word(2) >= 0 && word(2) < 256;
            case 12 -> n >= 12 && n == 12 + (word(2) >> 4 & 63) && directed(n - 12, width);
            case 14 -> n == 36 && half(2) < 25 && (u(4) & 15) < width && (u(4) & 48) == 0;
            case 15 -> n == 16 && (u(15) & 15) < width && finite(2, 3);
            case 16 -> n == 88 && join();
            case 17 -> n == 32 && slot();
            case 18 -> n == 4 && word(2) >= 0 && word(2) <= 5;
            case 19 -> n == 4 && (word(2) == 0 || word(2) == 1);
            default -> false;
        };
    }

    private boolean directed(int count, int width) {
        int type = u(13) & 15;
        int event = u(2) & 15;

        if (type == 3) return count == 4;
        if (type == 0 && event >= 5 && event <= 8) return count == 2;

        return switch (count) {
            case 0, 1, 2, 4, 5, 6, 7, 8, 12, 13, 16, 28, 40 -> true;
            default -> (event == 1 || event == 2) && width > 8 && (count == width || count == width + 4);
        };
    }

    private boolean join() {
        if (word(2) < 1 || word(2) > 2 || !terminated(82, 5)) return false;

        for (int i = 0; i < word(2); i++) {
            int team = half(42 + 2 * i);
            int skin = half(46 + 2 * i);

            if (team > 7 && team != 255 && team != 65535 || skin >= 22 && skin != 65535 || !terminated(50 + 16 * i, 16)) return false;
        }

        return true;
    }

    private boolean slot() {
        if (word(2) < 0 || word(2) > 1) return false;

        return switch (u(8)) {
            case 0, 6 -> (u(6) < 8 || u(6) == 255) && u(7) < 22 && terminated(9, 16) && terminated(25, 5);
            case 1, 2, 3, 4, 8 -> true;
            default -> false;
        };
    }

    // Three continuations signal a literal with four more bits.
    private boolean pad(int n) {
        if (n < 32) return false;

        int bits = 0;

        for (int mask = u(25) >> 4; mask != 0; mask >>= 1) {
            if ((mask & 1) == 0) continue;

            for (int i = 0; i < 3; i++) {
                bits += 4;

                if (32 + bits / 8 >= n) return false;

                int stop = u(34 + bits / 8) & 128 >> bits % 8;
                bits++;

                if (stop != 0) break;
                if (i == 2) bits += 4;
            }
        }

        int end = 32 + (bits + 7) / 8;
        return (u(25) & 1) != 0 ? n == end + 17 && finite(end + 7, 3) : n == end;
    }

    private boolean unit(int n, int width) {
        if (n < 24 || n > 128 || word(2) != n || word(6) < 0 || word(6) >= width) return false;

        int op = word(10);
        int uid = word(14);
        int arg = word(22);

        if ((uid >> 24 & 15) != 2 || uid >>> 28 >= width) return false;

        if (op == 3) {
            if (arg < 0 || arg > 10 || n != 24 + 4 * arg || uid >>> 28 != word(6)) return false;

            for (int i = 0; i < arg; i++) if (u(29 + 4 * i) != u(17)) return false;

            return true;
        }

        return switch (op) {
            case 0 -> uid >>> 28 == word(6) && switch (arg) {
                case 0x109A -> n == 52 && finite(26, 3) && word(50) >= -1 && word(50) < 4096;
                case 0x109D -> n == 68 && finite(26, 3) && word(66) >= -1 && word(66) < 4096;
                case 0x109F -> n == 32 && word(26) >= 0 && word(26) < 4096;
                case 0x1A1B -> n == 40 && word(26) >= 0 && word(26) < 4096;
                case 0x19F6, 0x1A91 -> n == 28 && word(26) >= 0 && word(26) < 4096;
                default -> false;
            };
            case 1 -> n == 24 || switch (arg) {
                case 0 -> n == 28 || n == 36 || n == 40;
                case 1, 2 -> n == 28 || arg == 2 && n == 76;
                case 3 -> n == 28 || n == 32;
                case 5 -> n == 36;
                case 7 -> n == 40;
                default -> false;
            };
            case 2 -> n == 24 && arg == uid;
            case 4, 5 -> n == 28 && arg >= 0 && arg < width && (op != 4 || arg == word(6));
            case 6 -> n == 24 && arg == word(6);
            default -> false;
        };
    }
}
