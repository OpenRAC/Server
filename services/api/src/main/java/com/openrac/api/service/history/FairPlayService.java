package com.openrac.api.service.history;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.history.FlagEvidenceResponse;
import com.openrac.api.model.message.history.FlagResponse;
import com.openrac.api.model.message.history.ObservationResponse;
import com.openrac.api.model.message.history.SignedParticipationResponse;
import com.openrac.api.model.message.history.VerdictResponse;
import com.openrac.api.model.request.FlagQuery;
import com.openrac.api.model.telemetry.Verdict;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.service.network.EventService;
import com.openrac.api.system.constants.TelemetryConstants;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.results.SignedResultRow;
import com.openrac.common.database.telemetry.TelemetryEventDao;
import com.openrac.common.database.telemetry.TelemetryEventRow;
import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.model.fairplay.Trust;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.SignedResult;

import java.util.List;

/**
 * Shows what the fair play checks found, and records what staff make of it. A verdict changes how much
 * a reporter's word counts, and never sanctions anyone.
 */

public final class FairPlayService {
    private final Storage storage;
    private final EventService events;
    private final TrustService trust;

    /**
     * @param storage Finds the signed result of the same match.
     * @param events Describes the events behind the flags.
     * @param trust Knows what is on record about an account.
     */

    public FairPlayService(Storage storage, EventService events, TrustService trust) {
        this.storage = storage;
        this.events = events;
        this.trust = trust;
    }

    /**
     * @param sql The request's transaction.
     * @param query Which flags to show.
     * @param page Which part of the list.
     * @return The flags, the latest first, and one more when there are.
     */

    public List<FlagResponse> getFlags(Sql sql, FlagQuery query, PageRequest page) {
        return new TelemetryEventDao(sql).findFlags(query.source(), query.server(), query.since(), page.getProbe(), page.offset()).stream()
                .map(this::describe).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param id A flag.
     * @return Everything staff need to judge it.
     */

    public FlagEvidenceResponse getEvidence(Sql sql, long id) {
        TelemetryEventRow flag = new TelemetryEventDao(sql).findFlag(id);
        if (flag == null) throw ApiException.missing();

        Evidence evidence = JsonUtils.fromJson(flag.evidence(), Evidence.class);
        // The server's own checks record only their outcome.
        List<String> checks = evidence == null ? List.of(flag.reason()) : Evidence.getChecks(evidence.mask());
        List<Evidence.Sample> samples = evidence == null ? List.of() : evidence.decode();
        // A guest has no record to show.
        Trust record = flag.account() > 0 ? trust.find(sql, flag.registration(), flag.account()) : null;

        return new FlagEvidenceResponse(describe(flag), evidence == null ? null : describe(evidence), checks, samples, record,
                record == null ? null : record.score(), findParticipation(sql, flag, evidence));
    }

    /**
     * Records the one verdict a player's claim gets.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param id The claim.
     * @param verdict What the evidence shows.
     * @return The claim's new state.
     */

    public VerdictResponse review(Sql sql, StaffPrincipal actor, long id, Verdict verdict) {
        TelemetryEventDao claims = new TelemetryEventDao(sql);
        TelemetryEventRow claim = claims.findClaim(id);
        if (claim == null) throw ApiException.missing();
        // Nobody judges a claim they are part of.
        if (actor.id() == claim.account() || actor.id() == claim.reporter()) throw ApiException.forbidden();
        if (!claim.verdict().equals(Verdict.PENDING)) throw new ApiException(409, "REVIEWED", "This incident already has a decision.");

        claims.updateVerdict(id, verdict.name(), actor.id());
        return new VerdictResponse(id, verdict.name());
    }

    /**
     * @param flag A flag.
     * @return It as staff see it in a list.
     */

    private FlagResponse describe(TelemetryEventRow flag) {
        return new FlagResponse(events.describeWithServer(flag), flag.source(), flag.verdict(), flag.weight());
    }

    /**
     * @param evidence What came with a flag.
     * @return Where and by whom it was seen.
     */

    private static ObservationResponse describe(Evidence evidence) {
        return new ObservationResponse(Integer.toUnsignedLong(evidence.generation()), evidence.slot(), evidence.map(), evidence.mode(),
                evidence.reporter(), evidence.reporterSession(), evidence.durationMs());
    }

    /**
     * Looks up whether the signed scoreboard of the same match lists the player. It proves nothing else.
     * @param sql The request's transaction.
     * @param flag A flag.
     * @param evidence What came with it, or null.
     * @return The player's line, or null without a match that fits.
     */

    private SignedParticipationResponse findParticipation(Sql sql, TelemetryEventRow flag, Evidence evidence) {
        // Guests and untracked matches have no signed line.
        if (flag.account() <= 0 || flag.result() == null) return null;

        SignedResultRow stored = storage.getResults(sql).find(flag.result());
        SignedResult result = stored == null ? null : SignedResult.read(stored.envelope());
        if (result == null || !result.isVerified()) return null;

        Match match = result.match();
        boolean sameMatch = flag.result().equals(match.id()) && flag.time() >= match.start() && flag.time() <= match.end();
        if (!sameMatch || evidence != null && !isSameLevel(evidence, match)) return null;

        for (RosterEntry line : match.roster()) {
            boolean samePlayer = line.seat().account() == flag.account();
            // A second player on the same console has another slot.
            boolean sameSlot = evidence == null || evidence.slot() < 0 || evidence.slot() == line.seat().slot();
            if (samePlayer && sameSlot) return new SignedParticipationResponse(match.id(), match.isComplete(), line.state(), line.played(),
                    line.seat().slot(), line.score().kills(), line.score().deaths(), TimeUtils.toIso(match.end()));
        }
        return null;
    }

    /**
     * @param evidence What came with a flag.
     * @param match A signed match.
     * @return Whether both were on one level, whichever overlay numbered it.
     */

    private static boolean isSameLevel(Evidence evidence, Match match) {
        return evidence.mode() == match.mode()
                && evidence.map() % TelemetryConstants.MAPS_PER_OVERLAY == match.map() % TelemetryConstants.MAPS_PER_OVERLAY;
    }
}
