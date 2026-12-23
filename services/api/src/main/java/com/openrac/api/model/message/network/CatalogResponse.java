package com.openrac.api.model.message.network;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;
import java.util.Map;

/**
 * Every code the API uses, with its name.
 * @param games The games.
 * @param discs The discs.
 * @param modSets The mod sets without a name of their own.
 * @param maps Each game's maps.
 * @param modes Each game's modes.
 */

public record CatalogResponse(List<Code> games, List<Code> discs, List<Code> modSets, Map<String, List<Number>> maps,
                              Map<String, List<Number>> modes) implements MessageResponse {
    /**
     * @param code What the other answers carry.
     * @param name What people call it.
     */

    public record Code(String code, String name) {}

    /**
     * @param id What the other answers carry.
     * @param name What people call it.
     */

    public record Number(int id, String name) {}
}
