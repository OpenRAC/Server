package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * A player's profile as the reader may see it.
 * @param account The player.
 * @param name Its current name.
 * @param tag The start of its key, or empty.
 * @param role Its staff role, or "player".
 * @param bio The player's own text.
 * @param stats Its totals on every board.
 * @param lastSeen Its last visit, or null when hidden.
 * @param matches Its recent games, or null when hidden.
 * @param clan Its clan, or null when in none.
 */

public record WebProfileResponse(long account, String name, String tag, String role, String bio, WebStatsResponse stats, String lastSeen,
                                 List<WebMatchResponse> matches, WebClanResponse clan) implements MessageResponse {}
