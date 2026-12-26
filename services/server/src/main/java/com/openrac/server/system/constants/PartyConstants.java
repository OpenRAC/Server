package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.utils.SettingUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Party tuning: how many players a game family holds, what a listing shows, the join codes, the
 * request rate and what happens when the host drops.
 */

public class PartyConstants {
    public static final int MAX_PARTY_SIZE = Environment.getInt("MAX_PARTY_SIZE", 4); // Host included.
    public static final int MAX_SLOTS = 24; // The largest room a family may set.
    public static final int MAX_GAMES_PER_IP = Math.max(1, Environment.getInt("MAX_GAMES_PER_IP", 4));

    public static final int CODE_LENGTH = RoomConstants.CODE_LENGTH;
    public static final String CODE_ALPHABET = RoomConstants.CODE_ALPHABET;

    /* The game family of a request that names none: every client from before families is a
       Ratchet & Clank 1 game, whose PAL and NTSC discs share one world (openrac_api.world_family). */
    public static final String DEFAULT_FAMILY = "rac1-60-1";
    public static final int MAX_FAMILY_LENGTH = 32;

    // Both native game lists retain only thirty-two rows.
    public static final int MAX_LISTED_PARTIES = Math.clamp(Environment.getInt("MAX_LISTED_PARTIES", 32), 0, RoomConstants.LIST_ROWS);
    public static final int MAX_DESCRIPTION_LENGTH = Math.clamp(Environment.getInt("MAX_DESCRIPTION_LENGTH", 48), 0, RoomConstants.LIST_TEXT_BYTES);

    // Bytes a host may list its party with.
    public static final int MAX_ADVERT_LENGTH = Math.clamp(Environment.getInt("MAX_ADVERT_LENGTH", RoomConstants.LIST_ADVERT_BYTES),
            0, RoomConstants.LIST_ADVERT_BYTES);

    // Requests that carry a policy version come from this family alone.
    public static final String VERSIONED_FAMILY = "rac3-60-1";
    public static final int MAX_VERSIONED_PLAYERS = 2; // Game slots one of its consoles may fill.
    public static final int MAX_NAME_BYTES = 64; // The name as CREATE2 sends it, before it is cut.
    public static final int MAX_KEY_BYTES = 64; // A player's key in hex.
    public static final int MAX_PING_LIMIT = 2000; // The longest round trip a host may ask for, in ms.

    // Only these families get voice, markers and movement generations.
    public static final Set<String> RELAYED_FAMILIES = Set.of(VERSIONED_FAMILY, "rac3-pal-1", "rac3-ntsc-1");

    public static final int CLASSIC_WIDTH = 8; // For builds of those families that do not say theirs.

    // What a creator may set in a policy's flags.
    public static final int CREATOR_FLAGS = RoomConstants.LIST_HIDDEN | RoomConstants.LIST_VOICE | RoomConstants.LIST_TRUSTED;

    public static final int LIST_HEADER_BYTES = 8; // Room for the frame, the opcode and the counts.

    public static final int RESERVATION_MILLIS = 20_000; // A seat waits this long for its confirmation.
    public static final int EMPTY_PARTY_MILLIS = 120_000; // A party whose members all dropped waits this long.

    public static final long CLEAN_MATCH_NANOS = 30_000_000_000L; // A shorter match earns nobody a clean record.
    public static final int HOST_ACTION_MILLIS = 60_000; // A host that removed somebody or left this recently threw the match.

    // Party requests per connection: a burst, then the steady rate per second.
    public static final int PARTY_BURST = Environment.getInt("PARTY_BURST", 5);
    public static final int PARTY_PER_SECOND = Environment.getInt("PARTY_PER_SECOND", 1);

    public static final int HOST_GRACE_SECONDS = Environment.getInt("HOST_GRACE_SECONDS", 15); // Then the next host takes over.

    private static final String DEFAULT_FAMILY_SIZES = "rac3-60-1:24,rac3-pal-1:24,rac3-ntsc-1:24"; // What OpenRAC's Up Your Arsenal holds.

    private static final Map<String, Integer> familyPartySizes = parseSizes(Environment.getString("FAMILY_PARTY_SIZES", DEFAULT_FAMILY_SIZES));

    // Families whose games can carry on under a host the server picks.
    private static final Set<String> electingFamilies = SettingUtils.parseList(Environment.getString("HOST_ELECTION_FAMILIES", "rac3-60-1,rac3-pal-1,rac3-ntsc-1"));

    /**
     * Reads the per-family party sizes.
     * @param text Pairs of a family and its size, as "family:size,...".
     * @return The sizes by family, each kept within the slot limit.
     */

    private static Map<String, Integer> parseSizes(String text) {
        Map<String, Integer> sizes = new HashMap<>();

        for (String pair : text.split(",")) {
            String[] parts = pair.strip().split(":");

            // Only a broken setting has a malformed pair.
            if (parts.length != 2) continue;

            sizes.put(parts[0].strip(), Math.max(1, Math.min(MAX_SLOTS, Integer.parseInt(parts[1].strip()))));
        }

        return sizes;
    }

    /**
     * @param family A game family.
     * @return How many players a party of that family holds, the host included.
     */

    public static int getPartySize(String family) {
        return familyPartySizes.getOrDefault(family, MAX_PARTY_SIZE);
    }

    /**
     * @param family A game family.
     * @return Whether the server picks a new host when a party of that family loses its own.
     */

    public static boolean electsHost(String family) {
        return electingFamilies.contains(family);
    }
}
