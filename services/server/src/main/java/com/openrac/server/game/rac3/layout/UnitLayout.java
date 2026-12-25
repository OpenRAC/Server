package com.openrac.server.game.rac3.layout;

import com.openrac.common.net.packets.model.rac3.UnitOperation;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.PlayerNumber;
import com.openrac.server.system.constants.Rac3Constants;

/**
 * Checks a unit message: the header every one shares, then the body of its operation.
 */

final class UnitLayout {
    private UnitLayout() {}

    /**
     * Checks a unit message, told apart by its operation.
     * @param message The message.
     * @param size The body size after the channel byte.
     * @param width The number of client slots in the party.
     * @return Whether the operation's layout and ids are in range.
     */

    static boolean isValid(GameMessage message, int size, int width) {
        // Word 2 repeats the size.
        if (size < Rac3Constants.UNIT_HEADER_BYTES || size > Rac3Constants.MAX_UNIT_BYTES || message.getInt(2) != size) return false;

        int client = message.getInt(Rac3Constants.UNIT_CLIENT_OFFSET);
        int uid = message.getInt(Rac3Constants.UNIT_UID_OFFSET);
        int creator = PlayerNumber.getCreator(uid, width);
        int argument = message.getInt(Rac3Constants.UNIT_ARGUMENT_OFFSET);

        // The sender is a party client.
        if (client < 0 || client >= width) return false;
        // A UID carries unit marker 2 and a party creator.
        if ((uid >> 24 & 15) != 2 || creator >= width) return false;

        return switch (UnitOperation.get(message.getInt(Rac3Constants.UNIT_OPERATION_OFFSET))) {
            // A create comes from its creator and has one size per class.
            case CREATE -> creator == client && isCreate(message, size, argument);
            // An update is bare or has one size per kind.
            case UPDATE -> size == Rac3Constants.UNIT_HEADER_BYTES || isUpdate(size, argument);
            // A destroy names its own UID as the argument.
            case DESTROY -> size == Rac3Constants.UNIT_HEADER_BYTES && argument == uid;
            // The sender created the group.
            case GROUP -> creator == client && isGroup(message, size, argument, uid, creator, width);
            // Both name a client, a request only its sender.
            case REQUEST -> size == 28 && argument >= 0 && argument < width && argument == client;
            case HANDOFF -> size == 28 && argument >= 0 && argument < width;
            // A claim names its sender in the argument.
            case CLAIM -> size == Rac3Constants.UNIT_HEADER_BYTES && argument == client;
            case null -> false;
        };
    }

    /**
     * Checks a new unit against the layout of its class.
     * @param message The message.
     * @param size The body size after the channel byte.
     * @param unitClass The class it creates.
     * @return Whether the class exists and its fields are in range.
     */

    private static boolean isCreate(GameMessage message, int size, int unitClass) {
        return switch (unitClass) {
            // Both carry a position and an optional spawn point.
            case Rac3Constants.UNIT_CLASS_109A -> size == 52 && message.isFinite(26, 3) && isSpawn(message.getInt(50), -1);
            case Rac3Constants.UNIT_CLASS_SHOCK_DROID -> size == 68 && message.isFinite(26, 3) && isSpawn(message.getInt(66), -1);
            // The rest always name their spawn point.
            case Rac3Constants.UNIT_CLASS_109F -> size == 32 && isSpawn(message.getInt(26), 0);
            case Rac3Constants.UNIT_CLASS_1A1B -> size == 40 && isSpawn(message.getInt(26), 0);
            case Rac3Constants.UNIT_CLASS_19F6, Rac3Constants.UNIT_CLASS_1A91 -> size == 28 && isSpawn(message.getInt(26), 0);
            default -> false;
        };
    }

    /**
     * @param spawn A spawn point.
     * @param lowest The lowest value its class sends, -1 where it may have none.
     * @return Whether it is in range.
     */

    private static boolean isSpawn(int spawn, int lowest) {
        return spawn >= lowest && spawn < Rac3Constants.MAX_UNIT_SPAWN;
    }

    /**
     * @param size The body size after the channel byte.
     * @param kind What the update changes.
     * @return Whether the size is one the console sends for that kind.
     */

    private static boolean isUpdate(int size, int kind) {
        return switch (kind) {
            // Kind 0 has three possible sizes.
            case 0 -> size == 28 || size == 36 || size == 40;
            case 1 -> size == 28;
            // Kind 2 has a longer form.
            case 2 -> size == 28 || size == 76;
            case 3 -> size == 28 || size == 32;
            case 5 -> size == 36;
            case 7 -> size == 40;
            default -> false;
        };
    }

    /**
     * Checks the members a group lists after the header.
     * @param message The message.
     * @param size The body size after the channel byte.
     * @param members How many it lists.
     * @param group The group's id.
     * @param creator The client the group names.
     * @param width The number of client slots in the party.
     * @return Whether every member is a unit of the group's creator.
     */

    private static boolean isGroup(GameMessage message, int size, int members, int group, int creator, int width) {
        // The count decides the size.
        if (members < 0 || members > Rac3Constants.MAX_UNIT_GROUP || size != Rac3Constants.UNIT_HEADER_BYTES + Integer.BYTES * members) return false;

        for (int i = 0; i < members; i++) {
            int member = message.getInt(26 + Integer.BYTES * i);

            // Members share their group's creator and marker.
            if (member >>> 24 != group >>> 24 || PlayerNumber.getCreator(member, width) != creator) return false;
        }

        return true;
    }
}
