package com.openrac.server.game.rac3;

import com.openrac.server.system.constants.Rac3Constants;
import com.openrac.server.system.constants.MessageConstants;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** The v1 settings words are little endian even on an otherwise big endian connection. */

public final class Rac3Advert {
    private Rac3Advert() {}

    /**
     * Reads how many players a host's advert admits. The channel is unrelated to the map. Option 16
     * is the one-based selection in GenericField3.
     * @param advert The advert, version byte first.
     * @param ceiling The most the party holds.
     * @return The player limit, or 0 when the advert is malformed.
     */

    public static int limit(byte[] advert, int ceiling) {
        // Only the first version is laid out like this.
        if (advert.length < Rac3Constants.MIN_ADVERT_BYTES || advert.length > Rac3Constants.MAX_ADVERT_BYTES
                || advert[0] != Rac3Constants.ADVERT_VERSION) return 0;

        ByteBuffer settings = ByteBuffer.wrap(advert).order(ByteOrder.LITTLE_ENDIAN);
        int least = settings.getInt(1);
        int most = settings.getInt(5);

        // The host's range must leave room in its own party.
        if (least < 0 || least > most || most < 1 || most > MessageConstants.MAX_CLIENTS || least > ceiling) return 0;

        // A damaged row would show nonsense in every client's list.
        if (!hasValidGame(settings) || !hasName(advert) || !hasValidRows(advert)) return 0;

        return Math.min(ceiling, most);
    }

    /**
     * @param settings The advert's words.
     * @return Whether its channel, rules, map, mode and status are in range.
     */

    private static boolean hasValidGame(ByteBuffer settings) {
        int channel = settings.getInt(9);
        int rules = settings.getInt(17);
        int packed = settings.getInt(29);
        int status = settings.getInt(33);
        int map = packed >>> 3 & 31;
        int mode = packed >>> 11 & 3;

        return channel >= 0 && rules >= 0 && rules <= 2 && map >= 1 && map <= Rac3Constants.ADVERT_MAPS && mode <= 2 && status >= 0 && status <= 3;
    }

    /**
     * @param advert The advert.
     * @return Whether its name ends inside its field.
     */

    private static boolean hasName(byte[] advert) {
        for (int i = Rac3Constants.ADVERT_NAME_OFFSET; i < Rac3Constants.ADVERT_NAME_END; i++)
            // The game reads up to the zero byte.
            if (advert[i] == 0) return true;

        return false;
    }

    /**
     * @param advert The advert.
     * @return Whether the optional rows after the settings fill exactly what they announce.
     */

    private static boolean hasValidRows(byte[] advert) {
        int end = Rac3Constants.MIN_ADVERT_BYTES;

        // Older hosts end at the settings.
        if (advert.length == end) return true;

        int rows = Byte.toUnsignedInt(advert[end]);

        return rows <= Rac3Constants.MAX_ADVERT_ROWS && advert.length == end + 1 + rows * Rac3Constants.ADVERT_ROW_BYTES;
    }
}
