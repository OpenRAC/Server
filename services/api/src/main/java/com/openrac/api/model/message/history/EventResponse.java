package com.openrac.api.model.message.history;

/**
 * One thing that happened on a server.
 * @param type Its kind.
 * @param room The room's code.
 * @param account The account it is about, zero for a guest.
 * @param session The session it is about.
 * @param reason What caused it.
 * @param channel The part of the game it touched.
 * @param count How many times.
 * @param round The integrity round, zero elsewhere.
 * @param time When.
 * @param server The server's registration, absent on the event stream.
 * @param id Its number, absent until it is stored.
 * @param serverName The server's name, absent where the context names it.
 */

public record EventResponse(String type, String room, long account, int session, String reason, String channel, long count, int round,
                            String time, Integer server, Long id, String serverName) {}
