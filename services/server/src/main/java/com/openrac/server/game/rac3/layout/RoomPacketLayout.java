package com.openrac.server.game.rac3.layout;

import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.server.game.rac3.Rac3Message;
import com.openrac.server.system.constants.Rac3Constants;
import com.openrac.server.system.constants.RelayConstants;

/**
 * Checks a room packet, told apart by its channel byte. Sizes count the bytes after the class and
 * channel bytes; offsets count from the class byte.
 */

final class RoomPacketLayout {
    private RoomPacketLayout() {}

    /**
     * Checks a room packet against its channel's layout.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether the packet fits. A kill's killer is a player, -1, or a unit class as -10..-7
     *         (func_L39_0066F558).
     */

    static boolean isValid(Rac3Message message, int width) {
        int size = message.getSize() - 2;
        RoomChannel channel = RoomChannel.get(message.getByte(1));

        return switch (channel) {
            // These name their client in byte 2.
            case PLAYER_STATE_CHANGE -> size == 28 && message.getByte(2) < width && message.isFinite(6, 6);
            case PLAYER_SPAWN -> size == 32 && message.getByte(2) < width && message.isFinite(6, 6);
            // One fixed size and three floats.
            case DAMAGE_EVENT -> size == 32 && message.isFinite(2, 3);
            // A value from one to four.
            case PROXIMITY_TRIGGER -> size == 3 && message.getByte(3) >= 1 && message.getByte(3) <= 4;
            // A fixed tag in byte 33.
            case VEHICLE_UPDATE -> size == 36 && (message.getByte(33) & 15) == 3 && message.isFinite(2, 6);
            case PLAYER_KILLED -> size == 12 && isKiller(message.getByte(2), width) && message.getByte(4) < width && message.getByte(6) < 16;
            case MATCH_STATE -> size == 104 && isMatchEvent(message.getByte(Rac3Constants.MATCH_EVENT_OFFSET));
            case UNIT_MESSAGE -> UnitLayout.isValid(message, size, width);
            case PLAYER_STATE_STREAM -> isPadStream(message, size);
            // One small number.
            case OBJECT_LINK -> size == 8 && message.getInt(2) >= 0 && message.getInt(2) < 256;
            // The first word announces the payload's size.
            case DELAYED_DIRECTED_MESSAGE -> size >= 12 && size == 12 + (message.getInt(2) >> 4 & 63) && isDirected(message, size - 12, width);
            // Target and shooter are seats of the room, the floats real.
            case HIT_CLAIM -> size == Rac3Constants.HIT_CLAIM_BYTES && message.getByte(Rac3Constants.HIT_CLAIM_TARGET_OFFSET) < width
                    && message.getByte(Rac3Constants.HIT_CLAIM_SHOOTER_OFFSET) < width
                    && message.isFinite(Rac3Constants.HIT_CLAIM_FLOATS_OFFSET, Rac3Constants.HIT_CLAIM_FLOATS);
            // The client sits in the low nibble of byte 4.
            case WEAPON_FIRE -> size == 36 && message.getShort(2) < 25 && (message.getByte(4) & 15) < width && (message.getByte(4) & 48) == 0;
            // The client sits in the low nibble of byte 15.
            case KNOCKBACK -> size == 16 && (message.getByte(15) & 15) < width && message.isFinite(2, 3);
            case ROOM_JOIN_REQUEST -> size == 88 && isJoin(message);
            case SLOT_UPDATE -> size == 32 && isSlotState(message);
            // One value from zero to five.
            case ROOM_JOIN_ANSWER -> size == 4 && message.getInt(2) >= 0 && message.getInt(2) <= 5;
            // A zero or one flag.
            case TALKING_FLAG -> size == 4 && (message.getInt(2) == 0 || message.getInt(2) == 1);
            case null, default -> false;
        };
    }

    /**
     * @param killer The killer's byte.
     * @param width The number of client slots in the party.
     * @return Whether it is a player, -1, or a unit class (-10..-7).
     */

    private static boolean isKiller(int killer, int width) {
        return killer < width || killer == Rac3Constants.UNSET_BYTE || killer >= 0xF6 && killer <= 0xF9;
    }

    /**
     * @param event The event byte of a MATCH_STATE packet.
     * @return Whether the game knows it.
     */

    private static boolean isMatchEvent(int event) {
        return event < 8 || event >= Rac3Constants.FIRST_MATCH_EVENT && event <= Rac3Constants.MATCH_END_EVENT;
    }

    /**
     * Checks the payload size of a directed send against its type and event.
     * @param message The message.
     * @param count The payload bytes after the 12 byte header.
     * @param width The number of client slots in the party.
     * @return Whether the size is one the console sends.
     */

    private static boolean isDirected(Rac3Message message, int count, int width) {
        int type = message.getByte(13) & 15;
        int event = message.getByte(2) & 15;

        // Type 3 always carries one word.
        if (type == 3) return count == 4;
        // Events 5 to 8 of type 0 carry two bytes.
        if (type == 0 && event >= 5 && event <= 8) return count == 2;

        return switch (count) {
            // These sizes are the fixed payloads of the other events.
            case 0, 1, 2, 4, 5, 6, 7, 8, 12, 13, 16, 28, 40 -> true;
            // Wide parties add a per client table to events 1 and 2.
            default -> (event == 1 || event == 2) && width > Rac3Constants.RETAIL_CLIENTS && (count == width || count == width + 4);
        };
    }

    /**
     * Checks a join announcement of one or two players.
     * @param message The message.
     * @return Whether the player count, teams, skins and names are in range.
     */

    private static boolean isJoin(Rac3Message message) {
        int players = message.getInt(2);

        // A join lists one or two players and a terminated tail field.
        if (players < 1 || players > 2 || !message.isTerminated(82, Rac3Constants.CLAN_TAG_BYTES)) return false;

        for (int i = 0; i < players; i++) {
            int team = message.getShort(42 + 2 * i);
            int skin = message.getShort(46 + 2 * i);

            // The game writes an unset team in either width.
            boolean unsetTeam = team == Rac3Constants.UNSET_BYTE || team == Rac3Constants.UNSET_SHORT;

            // A set value must name a team or a skin.
            if (team >= Rac3Constants.DEATHMATCH_TEAMS && !unsetTeam || skin >= Rac3Constants.SKINS && skin != Rac3Constants.UNSET_SHORT) return false;
            // Names are drawn up to their zero byte.
            if (!message.isTerminated(50 + Rac3Constants.NAME_BYTES * i, Rac3Constants.NAME_BYTES)) return false;
        }

        return true;
    }

    /**
     * Checks a slot state report.
     * @param message The message.
     * @return Whether the player index and the state's fields are in range.
     */

    private static boolean isSlotState(Rac3Message message) {
        // The player index is zero or one.
        if (message.getInt(2) < 0 || message.getInt(2) > 1) return false;

        int team = message.getByte(6);

        return switch (message.getByte(Rac3Constants.SLOT_STATE_OFFSET)) {
            // States 0 and 6 carry team, skin and two text fields.
            case 0, 6 -> (team < Rac3Constants.DEATHMATCH_TEAMS || team == Rac3Constants.UNSET_BYTE) && message.getByte(7) < Rac3Constants.SKINS
                    && message.isTerminated(9, Rac3Constants.NAME_BYTES) && message.isTerminated(25, Rac3Constants.CLAN_TAG_BYTES);
            // These states carry nothing more.
            case 1, 2, 3, 4, 8 -> true;
            default -> false;
        };
    }

    /**
     * Checks a bit packed send. Three continuations signal a literal with four more bits.
     * @param message The message.
     * @param size The body size after the channel byte.
     * @return Whether the packed size matches what its flags announce.
     */

    private static boolean isPadStream(Rac3Message message, int size) {
        // The fixed header is 32 bytes.
        if (size < 32) return false;

        int flags = message.getByte(25);
        int bits = 0;

        for (int mask = flags >> 4 & (1 << getTicks(flags)) - 1; mask != 0; mask >>= 1) {
            // Only flagged fields are packed.
            if ((mask & 1) == 0) continue;

            for (int i = 0; i < 3; i++) {
                bits += 4;

                // The packed bits may not run past the end.
                if (32 + bits / 8 >= size) return false;

                int stop = message.getByte(34 + bits / 8) & 128 >> bits % 8;
                bits++;

                // A stop bit ends the field early.
                if (stop != 0) break;
                // Three continuations signal four more literal bits.
                if (i == 2) bits += 4;
            }
        }

        int end = 32 + (bits + 7) / 8;

        // Bit zero of byte 25 appends a 17 byte trailer.
        return (message.getByte(25) & 1) != 0 ? size == end + 17 && message.isFinite(end + 7, 3) : size == end;
    }

    /**
     * Counts the ticks of a movement packet that are real. Only those have packed fields.
     * @param flags Its byte 25.
     * @return All four, or fewer for a part.
     */

    private static int getTicks(int flags) {
        // The whole packet uses these bits otherwise.
        if ((flags & RelayConstants.STREAM_VIEW_MASK) != RelayConstants.STREAM_PART) return RelayConstants.STREAM_TICKS;

        // Three has the top bit, one only the next.
        return switch (flags & RelayConstants.STREAM_ODD_MASK) {
            case 0 -> 2;
            case RelayConstants.STREAM_ONE_TICK -> 1;
            default -> 3;
        };
    }
}
