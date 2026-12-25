package com.openrac.server.game.maps;

import com.openrac.common.system.constants.CustomMapConstants;

import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * The numbers this server calls its maps by while it runs. A file keeps its number, wherever it
 * came from and however often it goes and comes back.
 */

public final class MapNumbers {
    private final Map<String, Integer> numbers = new HashMap<>(); // By SHA-256.

    /**
     * @param digest A file's SHA-256.
     * @return Its number, from 1 up.
     * @throws InvalidMapException If there is no number left, which takes years.
     */

    public synchronized int get(byte[] digest) throws InvalidMapException {
        String hash = HexFormat.of().formatHex(digest);

        // The wire has two bytes for it.
        if (!numbers.containsKey(hash) && numbers.size() == CustomMapConstants.MAX_NUMBER) throw new InvalidMapException("restart the server to add more maps");

        return numbers.computeIfAbsent(hash, key -> numbers.size() + 1);
    }
}
