package com.openrac.api.model.message.network;

import com.google.gson.JsonObject;

/**
 * One game's menu.
 * @param family The game's code.
 * @param source Where the server found it.
 * @param revision The menu's fingerprint.
 * @param validation VALID, or INVALID when the game would refuse it.
 * @param description The menu itself, absent unless valid.
 */

public record MenuResponse(String family, String source, int revision, String validation, JsonObject description) {}
