package com.openrac.api.service.history;

import com.openrac.api.model.message.players.IdentityEntryResponse;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.system.constants.IdentityLogConstants;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads what the public identity log says about one player: every name and key it ever had.
 */

final class IdentityHistory {
    private static final Set<String> namings = Set.of("claim", "migrate"); // The subject is a name, in hex.
    private static final Set<String> keyings = Set.of("start", "link", "recover"); // The subject is a key.

    private final List<String> names = new ArrayList<>();
    private final List<String> keys = new ArrayList<>();
    private final List<IdentityEntryResponse> entries = new ArrayList<>();

    /**
     * @param playerKey The player's first key.
     * @param log Every log entry about it, the oldest first.
     */

    IdentityHistory(String playerKey, List<String> log) {
        keys.add(playerKey);
        for (String entry : log) read(entry.split(IdentityLogConstants.SEPARATOR));
    }

    /**
     * @param playerKey A player's first key.
     * @return What every log entry about it contains.
     */

    static String getMarker(String playerKey) {
        return IdentityLogConstants.MARKER + playerKey + IdentityLogConstants.SEPARATOR;
    }

    /**
     * @param fields One log entry.
     */

    private void read(String[] fields) {
        if (fields.length < IdentityLogConstants.FIELDS) return;

        String action = fields[IdentityLogConstants.ACTION_FIELD];
        String subject = fields[IdentityLogConstants.SUBJECT_FIELD];
        if (namings.contains(action)) names.add(new String(HexFormat.of().parseHex(subject), StandardCharsets.US_ASCII));
        if (keyings.contains(action)) keys.add(subject);

        long sequence = Long.parseLong(fields[IdentityLogConstants.SEQUENCE_FIELD]);
        String time = TimeUtils.toIso(Duration.ofSeconds(Long.parseLong(fields[IdentityLogConstants.TIME_FIELD])).toMillis());
        entries.add(new IdentityEntryResponse(sequence, time, action.toUpperCase(Locale.ROOT), fields[IdentityLogConstants.AUTHOR_FIELD]));
    }

    /**
     * @return Every name the player claimed, the oldest first.
     */

    List<String> getNames() {
        return names;
    }

    /**
     * @return Every key it used, the first one first.
     */

    List<String> getKeys() {
        return keys;
    }

    /**
     * @return The entries as staff see them, without signatures.
     */

    List<IdentityEntryResponse> getEntries() {
        return entries;
    }
}
