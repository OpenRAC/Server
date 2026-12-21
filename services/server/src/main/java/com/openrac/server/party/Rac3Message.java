package com.openrac.server.party;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * One complete Up Your Arsenal send, excluding its kind and optional send flags. The envelope is
 * big endian, the original console data is little endian. Inspect without moving any cursor.
 */

record Rac3Message(int kind, ByteBuffer body) {

    /**
     * Parses a send and checks it against the console's fixed layouts. A kind 10 send is a
     * kind 1 send with one flag byte in front.
     *
     * @param data The raw send, kind byte first.
     * @param width The number of client slots in the party.
     * @return The message, or null when it is malformed.
     */

    static Rac3Message decode(byte[] data, int width) {
        // The console never links fewer than one or more than 24 clients.
        if (data.length == 0 || width < 1 || width > 24) return null;

        int kind = data[0] & 255;
        int at = 1;

        // Kind 10 is kind 1 with a flag byte.
        if (kind == 10) {
            // A flag byte is required and only its low bits are defined.
            if (data.length < 2 || (data[1] & 0x2F) != 0) return null;

            kind = 1;
            at++;
        }

        Rac3Message message = new Rac3Message(kind, ByteBuffer.wrap(data, at, data.length - at).slice().order(ByteOrder.LITTLE_ENDIAN));

        // Only messages that match a known layout are relayed.
        return message.valid(width) ? message : null;
    }

    /**
     * Checks the body against the layout of this message's kind.
     *
     * @param width The number of client slots in the party.
     * @return True when the body is a layout the console can send.
     */

    private boolean valid(int width) {
        int n = size();

        return switch (kind) {
            // Application sends start with the marker byte 2.
            case 1 -> n >= 2 && u(0) == 2 && application(width);
            // Objects are settings or player records.
            case 2 -> object(width);
            // A release names one positive object id.
            case 3 -> n == 4 && network(0) > 0;
            // The second half of a wide settings object has two sizes.
            case 4 -> (n == 740 || n == 744) && network(0) > 0;
            // Extra scores carry nine bytes per player past the eighth.
            case 5 -> n >= 1 && u(0) > 8 && u(0) <= 24 && n == 1 + 9 * (u(0) - 8);
            // A roster lists the clients and their players.
            case 6 -> state(width);
            // A staging request has two sizes, the longer one carries names.
            case 7 -> (n == 8 || n == 37) && u(0) == 1 && u(1) < 2 && half(2) < 24 && half(4) < 22
                    && (half(6) == 0 || half(6) == 6)
                    && (n == 8 || u(8) > 0 && u(8) <= 15 && word(9) != 0 && terminated(13, 16) && terminated(29, 5));
            // An empty send has no payload.
            case 8 -> n == 0;
            // This send is empty or one flag byte of value one.
            case 9 -> n == 0 || n == 1 && u(0) == 1;
            default -> false;
        };
    }

    /**
     * Checks a settings or player object, told apart by its size.
     *
     * @param width The number of client slots in the party.
     * @return True when the object fits one of the two layouts.
     */

    private boolean object(int width) {
        int n = size();

        // These are the only object sizes the console creates.
        if (n != 160 && n != 436 && n != 440 && n != 444) return false;
        // Ids are positive and the creator is a party client.
        if (network(0) <= 0 || network(12) < 0 || network(12) >= width) return false;

        int owner = network(8);

        // A player belongs to its creator and a party slot.
        if (n == 160) return network(4) == 0 && owner == network(12) && word(100) >= 0 && word(100) < width
                && finite(16, 3) && finite(32, 3);

        // Settings are shared, so the owner is the creator or nobody.
        return network(4) == 1 && (owner == network(12) || owner == -1)
                && half(396) >= 40 && half(396) <= 55 && word(400) >= 0 && word(400) < 3
                && word(392) >= 0 && word(392) <= width;
    }

    /**
     * Checks a roster, which lists each client once with its player entries.
     *
     * @param width The number of client slots in the party.
     * @return True when the roster is well formed.
     */

    private boolean state(int width) {
        // The header names the roster's width and its entry count.
        if (size() < 3 || u(0) != 1 || u(1) < 1 || u(1) > 24 || u(2) > u(1) || u(2) > width) return false;
        // Entries are 30 bytes, and may append eight bytes each.
        if (size() != 3 + 30 * u(2) && size() != 3 + 38 * u(2)) return false;

        int[] seen = new int[2];

        for (int i = 0; i < u(2); i++) {
            int at = 3 + 30 * i;
            int client = u(at) & 127;
            int local = u(at) >> 7;

            // Each client and player pair appears once with sane values.
            if (client >= width || client >= u(1) || (seen[local] & 1 << client) != 0 || u(at + 1) > 1
                    || half(at + 2) >= 24 || half(at + 4) >= 22 || !terminated(at + 6, 5) || !terminated(at + 14, 16)) return false;

            seen[local] |= 1 << client;
        }

        // A second player needs its console's first player.
        return (seen[1] & ~seen[0]) == 0;
    }

    /**
     * Checks an application send, told apart by its channel byte.
     *
     * @param width The number of client slots in the party.
     * @return True when the send fits its channel's layout. A kill's killer is a player, -1, or
     *         a unit class as -10..-7 (func_L39_0066F558).
     */

    private boolean application(int width) {
        int n = size() - 2;

        return switch (u(1)) {
            // Channel 0 names its client in byte 2.
            case 0 -> n == 28 && u(2) < width && finite(6, 6);
            // Channel 1 has one fixed size and three floats.
            case 1 -> n == 32 && finite(2, 3);
            // Channel 2 holds a value from one to four.
            case 2 -> n == 3 && u(3) >= 1 && u(3) <= 4;
            // Channel 3 has a fixed tag in byte 33.
            case 3 -> n == 36 && (u(33) & 15) == 3 && finite(2, 6);
            // The killer is a player, -1, or a unit class (-10..-7).
            case 4 -> n == 12 && (u(2) < width || u(2) == 255 || u(2) >= 0xF6 && u(2) <= 0xF9) && u(4) < width && u(6) < 16;
            // Channel 5 allows only a few codes in byte 14.
            case 5 -> n == 104 && (u(14) < 8 || u(14) >= 128 && u(14) <= 130);
            // Channel 7 carries unit messages.
            case 7 -> unit(n, width);
            // Channel 9 is a bit packed message with a variable size.
            case 9 -> pad(n);
            // Channel 10 has the layout of channel 0.
            case 10 -> n == 32 && u(2) < width && finite(6, 6);
            // Channel 11 holds one small number.
            case 11 -> n == 8 && word(2) >= 0 && word(2) < 256;
            // Channel 12 sizes its payload in word 2.
            case 12 -> n >= 12 && n == 12 + (word(2) >> 4 & 63) && directed(n - 12, width);
            // Channel 14 names its client in the low nibble of byte 4.
            case 14 -> n == 36 && half(2) < 25 && (u(4) & 15) < width && (u(4) & 48) == 0;
            // Channel 15 names its client in the low nibble of byte 15.
            case 15 -> n == 16 && (u(15) & 15) < width && finite(2, 3);
            // Channel 16 lists one or two players.
            case 16 -> n == 88 && join();
            // Channel 17 has a state byte at offset 8.
            case 17 -> n == 32 && slot();
            // Channel 18 holds one value from zero to five.
            case 18 -> n == 4 && word(2) >= 0 && word(2) <= 5;
            // Channel 19 holds a zero or one flag.
            case 19 -> n == 4 && (word(2) == 0 || word(2) == 1);
            default -> false;
        };
    }

    /**
     * Checks the payload size of a channel 12 send against its type and event.
     *
     * @param count The payload bytes after the 12 byte header.
     * @param width The number of client slots in the party.
     * @return True when the size is one the console sends.
     */

    private boolean directed(int count, int width) {
        int type = u(13) & 15;
        int event = u(2) & 15;

        // Type 3 always carries one word.
        if (type == 3) return count == 4;
        // Events 5 to 8 of type 0 carry two bytes.
        if (type == 0 && event >= 5 && event <= 8) return count == 2;

        return switch (count) {
            // These sizes are the fixed payloads of the other events.
            case 0, 1, 2, 4, 5, 6, 7, 8, 12, 13, 16, 28, 40 -> true;
            // Wide parties add a per client table to events 1 and 2.
            default -> (event == 1 || event == 2) && width > 8 && (count == width || count == width + 4);
        };
    }

    /**
     * Checks a join announcement of one or two players.
     *
     * @return True when the player count, teams, skins and names are in range.
     */

    private boolean join() {
        // A join lists one or two players and a terminated tail field.
        if (word(2) < 1 || word(2) > 2 || !terminated(82, 5)) return false;

        for (int i = 0; i < word(2); i++) {
            int team = half(42 + 2 * i);
            int skin = half(46 + 2 * i);

            // Unset values are 255 or 65535, others must be in range.
            if (team > 7 && team != 255 && team != 65535 || skin >= 22 && skin != 65535 || !terminated(50 + 16 * i, 16)) return false;
        }

        return true;
    }

    /**
     * Checks a slot state report.
     *
     * @return True when the player index and the state's fields are in range.
     */

    private boolean slot() {
        // The player index is zero or one.
        if (word(2) < 0 || word(2) > 1) return false;

        return switch (u(8)) {
            // States 0 and 6 carry team, skin and two text fields.
            case 0, 6 -> (u(6) < 8 || u(6) == 255) && u(7) < 22 && terminated(9, 16) && terminated(25, 5);
            // These states carry nothing more.
            case 1, 2, 3, 4, 8 -> true;
            default -> false;
        };
    }

    /**
     * Checks a bit packed send. Three continuations signal a literal with four more bits.
     *
     * @param n The body size after the channel byte.
     * @return True when the packed size matches what its flags announce.
     */

    private boolean pad(int n) {
        // The fixed header is 32 bytes.
        if (n < 32) return false;

        int bits = 0;

        for (int mask = u(25) >> 4; mask != 0; mask >>= 1) {
            // Only flagged fields are packed.
            if ((mask & 1) == 0) continue;

            for (int i = 0; i < 3; i++) {
                bits += 4;

                // The packed bits may not run past the end.
                if (32 + bits / 8 >= n) return false;

                int stop = u(34 + bits / 8) & 128 >> bits % 8;
                bits++;

                // A stop bit ends the field early.
                if (stop != 0) break;
                // Three continuations signal four more literal bits.
                if (i == 2) bits += 4;
            }
        }

        int end = 32 + (bits + 7) / 8;

        // Bit zero of byte 25 appends a 17 byte trailer.
        return (u(25) & 1) != 0 ? n == end + 17 && finite(end + 7, 3) : n == end;
    }

    /**
     * Checks a unit message, told apart by its op code.
     *
     * @param n The body size after the channel byte.
     * @param width The number of client slots in the party.
     * @return True when the op's layout and ids are in range.
     */

    private boolean unit(int n, int width) {
        // The body size is repeated in word 2 and the sender is a client in the party.
        if (n < 24 || n > 128 || word(2) != n || word(6) < 0 || word(6) >= width) return false;

        int op = word(10);
        int uid = word(14);
        int arg = word(22);

        // A UID has the unit marker 2 and a creator inside the party.
        if ((uid >> 24 & 15) != 2 || uid >>> 28 >= width) return false;

        // Op 3 lists its members after the header.
        if (op == 3) {
            // The sender created the group, and members repeat one header byte.
            if (arg < 0 || arg > 10 || n != 24 + 4 * arg || uid >>> 28 != word(6)) return false;

            for (int i = 0; i < arg; i++) if (u(29 + 4 * i) != u(17)) return false;

            return true;
        }

        return switch (op) {
            // A create comes from its creator and has one size per class.
            case 0 -> uid >>> 28 == word(6) && switch (arg) {
                // Class 0x109A is 52 bytes with a bounded word.
                case 0x109A -> n == 52 && finite(26, 3) && word(50) >= -1 && word(50) < 4096;
                // Class 0x109D is 68 bytes with a bounded word.
                case 0x109D -> n == 68 && finite(26, 3) && word(66) >= -1 && word(66) < 4096;
                // Class 0x109F is 32 bytes with a bounded word.
                case 0x109F -> n == 32 && word(26) >= 0 && word(26) < 4096;
                // Class 0x1A1B is 40 bytes with a bounded word.
                case 0x1A1B -> n == 40 && word(26) >= 0 && word(26) < 4096;
                // These two classes are 28 bytes with a bounded word.
                case 0x19F6, 0x1A91 -> n == 28 && word(26) >= 0 && word(26) < 4096;
                default -> false;
            };
            // An update is bare or has one size per kind.
            case 1 -> n == 24 || switch (arg) {
                // Kind 0 has three possible sizes.
                case 0 -> n == 28 || n == 36 || n == 40;
                // Kinds 1 and 2 share a size, kind 2 has a longer one.
                case 1, 2 -> n == 28 || arg == 2 && n == 76;
                // Kind 3 has two sizes.
                case 3 -> n == 28 || n == 32;
                // Kind 5 has one size.
                case 5 -> n == 36;
                // Kind 7 has one size.
                case 7 -> n == 40;
                default -> false;
            };
            // A destroy names its own UID as the argument.
            case 2 -> n == 24 && arg == uid;
            // Ops 4 and 5 name a client, op 4 only its sender.
            case 4, 5 -> n == 28 && arg >= 0 && arg < width && (op != 4 || arg == word(6));
            // Op 6 names its sender in the argument.
            case 6 -> n == 24 && arg == word(6);
            default -> false;
        };
    }

    /**
     * Checks that a run of floats holds no NaN or infinity.
     *
     * @param at The body offset of the first float.
     * @param count The number of floats.
     * @return True when every float is finite.
     */

    private boolean finite(int at, int count) {
        for (int i = 0; i < count; i++) if (!Float.isFinite(body.getFloat(at + 4 * i))) return false;

        return true;
    }

    /**
     * @return The body size in bytes.
     */

    int size() {
        return body.limit();
    }

    /**
     * @param at The body offset.
     * @return The unsigned byte at the offset.
     */

    int u(int at) {
        return Byte.toUnsignedInt(body.get(at));
    }

    /**
     * @param at The body offset.
     * @return The unsigned little endian short at the offset.
     */

    int half(int at) {
        return Short.toUnsignedInt(body.getShort(at));
    }

    /**
     * @param at The body offset.
     * @return The little endian int at the offset.
     */

    int word(int at) {
        return body.getInt(at);
    }

    /**
     * @param at The body offset.
     * @return The int at the offset read as big endian.
     */

    int network(int at) {
        return Integer.reverseBytes(word(at));
    }

    /**
     * Tells whether a fixed size text field holds a zero byte.
     *
     * @param at The body offset of the field.
     * @param length The field size in bytes.
     * @return True when the field is terminated.
     */

    boolean terminated(int at, int length) {
        for (int i = 0; i < length; i++) if (u(at + i) == 0) return true;

        return false;
    }
}
