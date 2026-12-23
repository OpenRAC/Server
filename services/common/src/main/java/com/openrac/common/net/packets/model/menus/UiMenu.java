package com.openrac.common.net.packets.model.menus;

/**
 * One public menu file or its validation failure.
 * @param family The game family it is for.
 * @param source The file it came from.
 * @param validation VALID or INVALID.
 * @param revision The revision it carries.
 * @param json The part clients receive, empty when it is not valid.
 */

public record UiMenu(String family, String source, String validation, int revision, String json) {}
