package com.openrac.common.database.telemetry;

import java.util.UUID;

/**
 * One event a server reported, with what the fair play checks made of it.
 * @param id Its number, zero until it is stored.
 * @param time When it happened, in milliseconds since 1970.
 * @param server The server's registration number, which only lasts as long as the hub runs.
 * @param registration The hub's run and the registration number, which never repeat.
 * @param room The room's code.
 * @param account The account it is about, zero for a guest.
 * @param session The session it is about.
 * @param type The event's name.
 * @param reason What caused it.
 * @param channel The part of the game it touched.
 * @param count How many times it happened.
 * @param round The integrity round, zero elsewhere.
 * @param source Which fair play check raised it, empty for none.
 * @param evidence What the check recorded, as JSON, or null.
 * @param reporter The account that claimed it, zero for a guest or none.
 * @param weight How much the reporter's word counted then.
 * @param verdict What staff decided, or PENDING or OBSERVED.
 * @param result The signed result of the same match, or null.
 */

public record TelemetryEventRow(long id, long time, int server, String registration, String room, long account, int session, String type,
                                String reason, String channel, long count, int round, String source, String evidence, long reporter,
                                double weight, String verdict, UUID result) {}
