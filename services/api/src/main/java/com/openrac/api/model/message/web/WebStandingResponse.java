package com.openrac.api.model.message.web;

/**
 * One place on a leaderboard, held by a player or a clan.
 * @param account The player, or null on the clan board.
 * @param clan The clan, or null on a player board.
 * @param name The holder's name.
 * @param tag The holder's tag.
 * @param rank The place, shared by equal points.
 * @param games Games played.
 * @param wins Games won.
 * @param kills Players killed.
 * @param deaths Times it died.
 * @param points The points the board ranks by.
 */

public record WebStandingResponse(Long account, Long clan, String name, String tag, int rank, long games, long wins, long kills,
                                  long deaths, long points) {}
