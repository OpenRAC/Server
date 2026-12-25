package com.openrac.api.utils;

import com.openrac.api.net.http.QueryFilters;
import com.openrac.common.model.games.OnlineGame;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Reads the filters that several resources share. */

public final class FilterUtils {
    private static final Set<String> gameKeys = Arrays.stream(OnlineGame.values()).map(OnlineGame::getKey).collect(Collectors.toUnmodifiableSet());

    private FilterUtils() {}

    /**
     * @param filters A request's filters.
     * @return The online game its "game" names. Readers from before Deadlocked name none and mean Up Your Arsenal.
     */

    public static OnlineGame readGame(QueryFilters filters) {
        String key = filters.getChoice("game", gameKeys);

        return key.isEmpty() ? OnlineGame.UP_YOUR_ARSENAL : OnlineGame.find(key);
    }
}
