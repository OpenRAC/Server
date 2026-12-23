package com.openrac.api.model.message.network;

/**
 * Names for the codes beside them.
 * @param gameName The game.
 * @param mapName The map, absent for a game without maps.
 * @param modeName The mode, absent for a game without modes.
 */

public record GameNamesResponse(String gameName, String mapName, String modeName) {}
