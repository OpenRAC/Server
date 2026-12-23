package com.openrac.server;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Regions;
import com.openrac.server.hub.Mode;
import com.openrac.server.relay.RelayAuthority;
import com.openrac.system.Environment;
import com.openrac.utils.Utils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Limits and defaults this server decides on its own. Most come from the environment
 * (.env.defaults at the repository root, overridden by a local .env), read once it is loaded.
 */

public class Constants {
    public static final String NAME = Environment.getString("NAME", "OpenRAC Server");
    public static final String VERSION = "1.0.0";

    public static final String HOST = Environment.getString("HOST", "0.0.0.0");
    public static final int PORT = Environment.getInt("PORT", 7770);
    public static final int HTTP_PORT = Environment.getInt("HTTP_PORT", 7771); // The mod set store.

    public static final Mode MODE = Mode.get(Environment.getString("MODE", Mode.REGION.getName())); // A region, or a region and its hub.
    public static final String REGION_SETTING = readRegion(); // The code asked for, which may be unknown.
    public static final Regions REGION = Regions.get(REGION_SETTING); // Null for an unknown code, which stops the server.
    public static final String SERVER_NAME = Environment.getString("SERVER_NAME", "").strip(); // Empty: clients show the region alone.
    public static final String REGION_HOST = Environment.getString("REGION_HOST", ""); // Empty: the address the hub sees.
    public static final String HUB_ADDRESS = Environment.getString("HUB_ADDRESS", "hub.openrac.dev:7177"); // Where a region registers.
    public static final String REGION_KEY = Environment.getString("REGION_KEY", ""); // Sent to the hub, which may ask for one.
    public static final int REGION_REPORT_SECONDS = Environment.getInt("REGION_REPORT_SECONDS", 5); // The heartbeat to the hub.

    public static final int MAX_VERSION_LENGTH = 32;
    public static final int MAX_TOKEN_LENGTH = 64; // A hub session token is 43.

    // What the UDP offer says this server takes.
    public static final int FEATURES = NetworkConstants.FEATURE_KICK | NetworkConstants.FEATURE_RESUME | NetworkConstants.FEATURE_ADVERT
            | NetworkConstants.FEATURE_RELAY | NetworkConstants.FEATURE_UI;

    public static final int MAX_NAME_LENGTH = 16;
    public static final int MAX_CHAT_LENGTH = 128; // Encoded bytes.
    public static final int MAX_FAMILY_LENGTH = 32;
    public static final int MAX_UI_TEXT_LENGTH = 200; // Characters typed into a page's field.
    public static final int MAX_UI_KEY_LENGTH = 32; // A UI action key, an identifier of the description.
    public static final int TRUSTED_MIN_SCORE = Environment.getInt("TRUSTED_MIN_SCORE", 0);
    public static final int MAX_DESCRIPTION_LENGTH = Math.clamp(Environment.getInt("MAX_DESCRIPTION_LENGTH", 48), 0, NetworkConstants.LIST_TEXT_BYTES);
    public static final int MAX_ADVERT_LENGTH = Math.clamp(Environment.getInt("MAX_ADVERT_LENGTH", NetworkConstants.LIST_ADVERT_BYTES), 0, NetworkConstants.LIST_ADVERT_BYTES); // Bytes a host may list its party with.

    public static final int MAX_PARTY_SIZE = Environment.getInt("MAX_PARTY_SIZE", 4); // Host included.
    public static final int MAX_SLOTS = 24; // The largest room a family may set.
    public static final int MAX_LOCAL_PLAYERS = 4; // Game slots one console may fill.

    // Both native game lists retain only thirty-two rows.
    public static final int MAX_LISTED_PARTIES = Math.clamp(Environment.getInt("MAX_LISTED_PARTIES", 32), 0, NetworkConstants.LIST_ROWS);

    /* The game family of a request that names none: every client from before families is a
       Ratchet & Clank 1 game, whose PAL and NTSC discs share one world (openrac_api.world_family). */
    public static final String DEFAULT_FAMILY = "rac1-60-1";

    // Rate limits per connection: a burst, then the steady rate per second.
    public static final int CHAT_BURST = Environment.getInt("CHAT_BURST", 5);
    public static final int CHAT_PER_SECOND = Environment.getInt("CHAT_PER_SECOND", 1);
    public static final int PARTY_BURST = Environment.getInt("PARTY_BURST", 5);
    public static final int PARTY_PER_SECOND = Environment.getInt("PARTY_PER_SECOND", 1);
    public static final int DATA_BURST = Environment.getInt("DATA_BURST", 120); // 30 Hz state updates plus events.
    public static final int DATA_PER_SECOND = Environment.getInt("DATA_PER_SECOND", 60);
    public static final int RELAY_BURST = Environment.getInt("RELAY_BURST", 600); // Movement a newer frame replaces.
    public static final int RELAY_PER_SECOND = Environment.getInt("RELAY_PER_SECOND", 300);
    public static final int TIME_BURST = Environment.getInt("TIME_BURST", 5);
    public static final int TIME_PER_SECOND = Environment.getInt("TIME_PER_SECOND", 2);
    public static final int UI_BURST = Environment.getInt("UI_BURST", 5);
    public static final int UI_PER_SECOND = Environment.getInt("UI_PER_SECOND", 1);

    /* Every relayed frame, events included, draws from these. Play sends a few dozen frames a
       second, so only a client gone wrong reaches them. */
    public static final int RELAY_FLOOD_BURST = Environment.getInt("RELAY_FLOOD_BURST", 4000);
    public static final int RELAY_FLOOD_PER_SECOND = Environment.getInt("RELAY_FLOOD_PER_SECOND", 2000);
    public static final int RELAY_BYTES_BURST = Environment.getInt("RELAY_BYTES_BURST", 1_048_576);
    public static final int RELAY_BYTES_PER_SECOND = Environment.getInt("RELAY_BYTES_PER_SECOND", 524_288);

    // Payload bytes of a relayed frame that is not a room packet.
    public static final int MAX_RELAY_LENGTH = Math.clamp(Environment.getInt("MAX_RELAY_LENGTH", NetworkConstants.RELAY_BYTES), 0, NetworkConstants.RELAY_BYTES);

    /* Kinds only a party's host sends: log, enforce (drop from others) or off. Logging first shows
       whether any client sends them legitimately. */
    public static final RelayAuthority RELAY_AUTHORITY = RelayAuthority.get(Environment.getString("RELAY_AUTHORITY", "log"));

    // A receiver's outbound buffer: past high it stops taking replaceable state.
    public static final int WRITE_LOW_WATER = Environment.getInt("WRITE_LOW_WATER", 65_536);
    public static final int WRITE_HIGH_WATER = Environment.getInt("WRITE_HIGH_WATER", 262_144);
    public static final int RELAY_BACKLOG_BYTES = Environment.getInt("RELAY_BACKLOG_BYTES", 8_388_608); // Then it is closed.

    // Seconds between relay drop lines per session, and party statistics lines.
    public static final int DROP_LOG_SECONDS = Environment.getInt("DROP_LOG_SECONDS", 5);
    public static final int STATS_LOG_SECONDS = Environment.getInt("STATS_LOG_SECONDS", 10);

    // Dropped packets a connection may run up before it is closed.
    public static final int STRIKE_BURST = Environment.getInt("STRIKE_BURST", 20);
    public static final int STRIKES_FORGIVEN_PER_SECOND = Environment.getInt("STRIKES_FORGIVEN_PER_SECOND", 1);

    // Households and LAN parties reconnect while old connections still count per address.
    public static final int MAX_CONNECTIONS_PER_ADDRESS = Environment.getInt("MAX_CONNECTIONS_PER_ADDRESS", 16);
    public static final int UDP_TIMEOUT_SECONDS = Environment.getInt("UDP_TIMEOUT_SECONDS", 15); // Quiet UDP falls back to TCP.
    public static final int HELLO_TIMEOUT_SECONDS = Environment.getInt("HELLO_TIMEOUT_SECONDS", 10); // Hello within this, or closed.

    /* A dropped player keeps its slot this long; a client that has not been heard from for the
       idle time is taken for dropped, as a machine that dies closes nothing. */
    public static final int RESUME_SECONDS = Environment.getInt("RESUME_SECONDS", 120);
    public static final int PARTY_IDLE_SECONDS = Environment.getInt("PARTY_IDLE_SECONDS", 5);
    public static final int KEEP_ALIVE_IDLE_SECONDS = Environment.getInt("KEEP_ALIVE_IDLE_SECONDS", 30); // Covers a map load.
    public static final int HOST_GRACE_SECONDS = Environment.getInt("HOST_GRACE_SECONDS", 15); // Then the next host takes over.
    public static final int LOAD_IDLE_SECONDS = Environment.getInt("LOAD_IDLE_SECONDS", 120); // The longest silence LOADING asks for.

    // HELLO's relay protocol below this is told to update.
    public static final int CURRENT_PROTOCOL = 1;
    public static final boolean OFFICIAL = MODE == Mode.REGION && !Environment.getString("OFFICIAL_SERVER_KEY", "").isBlank()
            || MODE == Mode.ALL && Environment.getBoolean("OFFICIAL_HUB", false);
    public static final boolean REQUIRE_INTEGRITY = Environment.getBoolean("REQUIRE_INTEGRITY", OFFICIAL);
    public static final String CHECK_REQUIRED = "This server needs the game data check.";
    public static final int MIN_CLIENT_PROTOCOL = Math.clamp(Environment.getInt("MIN_CLIENT_PROTOCOL", 0), 0, 65535);
    public static final int MAX_CLIENT_PROTOCOL = Math.clamp(Environment.getInt("MAX_CLIENT_PROTOCOL", 65535), MIN_CLIENT_PROTOCOL, 65535);
    public static final int MAX_GAMES_PER_IP = Math.max(1, Environment.getInt("MAX_GAMES_PER_IP", 4));
    public static final int MAX_BUILD_LENGTH = 32;

    // Mod sets behind short codes: request sizes, and what is kept.
    public static final int MODSET_MAX_BODY_BYTES = Environment.getInt("MODSET_MAX_BODY_BYTES", 16_384); // Compressed.
    public static final int MODSET_MAX_JSON_BYTES = Environment.getInt("MODSET_MAX_JSON_BYTES", 65_536); // Inflated.
    public static final int MODSET_MAX_MODS = 40;
    public static final int MODSET_CAPACITY = Environment.getInt("MODSET_CAPACITY", 50_000);
    public static final int MODSET_TTL_DAYS = Environment.getInt("MODSET_TTL_DAYS", 30); // Refreshed by each read.
    public static final int MODSET_SAVE_MINUTES = Environment.getInt("MODSET_SAVE_MINUTES", 5);
    public static final String MODSET_FILE = Environment.getString("MODSET_FILE", "data/modsets.bin");
    public static final int MODSET_PUTS_PER_MINUTE = Environment.getInt("MODSET_PUTS_PER_MINUTE", 10); // Per address.
    public static final int MODSET_GETS_PER_MINUTE = Environment.getInt("MODSET_GETS_PER_MINUTE", 60); // Per address.
    public static final int HTTP_TIMEOUT_SECONDS = Environment.getInt("HTTP_TIMEOUT_SECONDS", 10); // Whole request, or closed.

    // Hosts' UI descriptions, one file per family or game.
    public static final String UI_DIRECTORY = Environment.getString("UI_DIRECTORY", "ui");

    // The host's own program behind its pages, an http(s) address, or empty for none.
    public static final String UI_HOOK = Environment.getString("UI_HOOK", "");

    public static final int MODSET_CODE_LENGTH = 8; // 40 bits of the alphabet below.
    public static final int CODE_LENGTH = NetworkConstants.CODE_LENGTH;
    public static final String CODE_ALPHABET = NetworkConstants.CODE_ALPHABET;

    private static final String DEFAULT_FAMILY_SIZES = "rac3-60-1:8,rac3-pal-1:8,rac3-ntsc-1:8"; // Up Your Arsenal shows 8.

    private static final Map<String, Integer> familyPartySizes = parseSizes(Environment.getString("FAMILY_PARTY_SIZES", DEFAULT_FAMILY_SIZES));

    // Families whose games can carry on under a host the server picks.
    private static final Set<String> electingFamilies = parseList(Environment.getString("HOST_ELECTION_FAMILIES", "rac3-60-1,rac3-pal-1,rac3-ntsc-1"));

    /**
     * Reads the region code from REGION. REGION_NAME, from before codes, stands in for one release
     * while REGION is left at LOCAL.
     * @return The code asked for, not yet checked against the list.
     */

    private static String readRegion() {
        String region = Environment.getString("REGION", Regions.LOCAL.name());
        String old = getOldRegion();

        // Without REGION_NAME, or with REGION set, REGION decides.
        if (old.isEmpty() || Regions.get(region) != Regions.LOCAL) return region;

        return old;
    }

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
     * Reads a comma separated list.
     * @param text The setting.
     * @return Its entries, trimmed, without empty ones.
     */

    private static Set<String> parseList(String text) {
        Set<String> entries = new HashSet<>();

        // A trailing comma leaves an empty entry.
        for (String entry : text.split(","))
            // Blank entries carry no setting.
            if (!entry.isBlank()) entries.add(entry.strip());

        return entries;
    }

    /**
     * @return REGION_NAME as an older .env sets it, empty when unset.
     */

    public static String getOldRegion() {
        return Environment.getString("REGION_NAME", "").strip();
    }

    /**
     * @return Whether SERVER_NAME fits the lists: printable ASCII within the length cap.
     */

    public static boolean isServerNameValid() {
        return Utils.isPrintable(SERVER_NAME, NetworkConstants.MAX_SERVER_NAME_LENGTH);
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
