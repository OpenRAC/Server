package com.openrac.api.model.message.players;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.Unwrapped;
import com.openrac.api.model.message.history.EventResponse;
import com.openrac.api.model.message.history.MatchResponse;
import com.openrac.api.model.message.moderation.BanResponse;
import com.openrac.api.model.message.network.SessionResponse;
import com.openrac.api.model.message.staff.AuditResponse;

import java.util.List;

/**
 * Everything staff may know about one account.
 * @param player Its public identity.
 * @param names Every name it has claimed, the oldest first.
 * @param playerKeys Every key it has held.
 * @param identityLog Its signed claims, renames and recoveries.
 * @param activity How it played, the most recent first.
 * @param sessions Where it is playing right now.
 * @param notes What staff wrote about it.
 * @param bans Its bans.
 * @param mutes Its mutes.
 * @param kicks When staff kicked it.
 * @param fairplay Refusals and failed checks it caused.
 * @param stats Its totals per game.
 * @param ladder Its values on the games' own ladders.
 * @param loginHistory Its password logins, absent without a database.
 * @param matches Its last matches.
 */

public record ProfileResponse(@Unwrapped PlayerResponse player, List<String> names, List<String> playerKeys,
                              List<IdentityEntryResponse> identityLog, List<ActivityResponse> activity, List<SessionResponse> sessions,
                              List<NoteResponse> notes, List<BanResponse> bans, List<PlayerMuteResponse> mutes, List<AuditResponse> kicks,
                              List<EventResponse> fairplay, List<TotalsResponse> stats, List<LadderResponse> ladder,
                              List<LoginResponse> loginHistory, List<MatchResponse> matches) implements MessageResponse {}
