package com.openrac.server.utils;

import java.util.HashSet;
import java.util.Set;

/**
 * Reads settings that hold more than one value.
 */

public class SettingUtils {

    /**
     * Reads a comma separated list.
     * @param text The setting.
     * @return Its entries, trimmed, without empty ones.
     */

    public static Set<String> parseList(String text) {
        Set<String> entries = new HashSet<>();

        // A trailing comma leaves an empty entry.
        for (String entry : text.split(","))
            // Blank entries carry no setting.
            if (!entry.isBlank()) entries.add(entry.strip());

        return Set.copyOf(entries);
    }
}
