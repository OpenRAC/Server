package com.openrac.common.database.history;

/**
 * A match the API saw end, whether or not anyone reported its scores.
 * @param id Its number, zero until it is stored.
 * @param server The server's registration number.
 * @param serverName The server's name.
 * @param region Its region.
 * @param room The room's code.
 * @param family The game family.
 * @param map The map.
 * @param mode The mode.
 * @param started When it started, in milliseconds since 1970.
 * @param ended When it ended.
 * @param participants Everyone who was in it, as JSON.
 */

public record ObservedMatchRow(long id, int server, String serverName, String region, String room, String family, int map, int mode,
                               long started, long ended, String participants) {}
