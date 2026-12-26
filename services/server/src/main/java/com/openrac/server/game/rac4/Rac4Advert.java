package com.openrac.server.game.rac4;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/** Reads what Deadlocked's port lists a game with: its mode, map, sizes, name and rules. */

public final class Rac4Advert {
    private Rac4Advert() {}

    /**
     * Reads how many players a host's advert admits.
     * @param advert The advert, version byte first.
     * @param ceiling The most the party holds.
     * @return The player limit, or 0 when the advert is malformed.
     */

    public static int limit(byte[] advert, int ceiling) {
        // Only the first version is laid out like this.
        if (advert.length != Rac4Constants.ADVERT_BYTES || advert[0] != Rac4Constants.ADVERT_VERSION) return 0;

        int players = Byte.toUnsignedInt(advert[3]);
        int capacity = Byte.toUnsignedInt(advert[4]);

        // A damaged row would show nonsense in every client's list.
        if (!OnlineGame.DEADLOCKED.isMode(Byte.toUnsignedInt(advert[1])) || !OnlineGame.DEADLOCKED.isMap(Byte.toUnsignedInt(advert[2]))
                || advert[5] < 0 || advert[5] > 1 || !hasName(advert)) return 0;

        // One player alone is no online game.
        if (capacity < 2 || capacity > MessageConstants.MAX_CLIENTS || players > capacity) return 0;

        return Math.min(ceiling, capacity);
    }

    /**
     * @param advert The advert.
     * @return Whether its name is plain text that ends inside its field.
     */

    private static boolean hasName(byte[] advert) {
        for (int i = 0; i < Rac4Constants.ADVERT_NAME_BYTES; i++) {
            byte letter = advert[Rac4Constants.ADVERT_NAME_OFFSET + i];

            // The game draws up to the zero byte.
            if (letter == 0) return i > 0;

            // Its fonts have the plain letters alone.
            if (letter < ' ' || letter > '~') return false;
        }

        return false;
    }
}
