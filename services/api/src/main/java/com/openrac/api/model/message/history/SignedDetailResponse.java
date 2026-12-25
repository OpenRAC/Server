package com.openrac.api.model.message.history;

import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.RosterEntry;

import java.util.List;

/**
 * What only a single signed match shows.
 * @param schema The envelope's version.
 * @param signature The signature.
 * @param rules The rules the host chose, one bit each.
 * @param individual Whether everyone played alone.
 * @param limit The score that ends it.
 * @param reason What ended it.
 * @param blue Blue's points.
 * @param red Red's points.
 * @param teams Every team's points, those two first.
 * @param hosts Who hosted, in order.
 * @param roster The scoreboard.
 */

public record SignedDetailResponse(int schema, String signature, int rules, boolean individual, int limit, int reason, int blue, int red,
                                   List<Integer> teams, List<HostElection> hosts, List<RosterEntry> roster) {}
