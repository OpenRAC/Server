package com.openrac.api.service.history;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.PageResponse;
import com.openrac.api.model.message.history.ReceiptResponse;
import com.openrac.api.model.message.history.SignedDetailResponse;
import com.openrac.api.model.message.history.SignedMatchResponse;
import com.openrac.api.model.message.history.SignedResultResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.system.constants.HistoryConstants;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.results.ResultDao;
import com.openrac.common.database.results.ResultReceiptRow;
import com.openrac.common.database.results.SignedResultRow;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.system.constants.ResultConstants;

import java.util.List;
import java.util.UUID;

/**
 * Shows the results servers signed. Every envelope is checked again before anyone sees what it says.
 */

public final class ResultService {
    private final Storage storage;

    /**
     * @param storage Holds the envelopes.
     */

    public ResultService(Storage storage) {
        this.storage = storage;
    }

    /**
     * @param sql The request's transaction.
     * @param page Which part of the list. It bounds how many signatures are checked.
     * @return The results without their scoreboards, the latest first, and one more when there are.
     */

    public List<SignedResultResponse> getResults(Sql sql, PageRequest page) {
        return storage.getResults(sql).findAll(page.getProbe(), page.offset()).stream().map(ResultService::describe).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param text A result's number.
     * @param page Which receipts to show with it.
     * @return The result with its scoreboard.
     */

    public SignedResultResponse getResult(Sql sql, String text, PageRequest page) {
        UUID id = parseId(text);
        ResultDao results = storage.getResults(sql);
        SignedResultRow row = require(results, id);
        SignedResult signed = readVerified(row);
        return new SignedResultResponse(id, row.issuer(), TimeUtils.toIso(row.ended()), signed != null, describeMatch(signed), describeDetail(signed),
                findReceipts(results, id, page), results.countConflicts(id));
    }

    /**
     * @param sql The request's transaction.
     * @param text A result's number.
     * @param page Which part of the list.
     * @return Every delivery of the result, also those the hub refused.
     */

    public PageResponse<ReceiptResponse> getReceipts(Sql sql, String text, PageRequest page) {
        UUID id = parseId(text);
        ResultDao results = storage.getResults(sql);
        require(results, id);
        return findReceipts(results, id, page);
    }

    /**
     * @param text A number as requests spell it.
     * @return The number.
     */

    private static UUID parseId(String text) {
        // UUID.fromString alone also takes shortened groups.
        if (!text.matches(HistoryConstants.RESULT_ID_PATTERN)) throw ApiException.invalid();

        return UUID.fromString(text);
    }

    /**
     * @param results The results.
     * @param id A result's number.
     * @return The result. A deleted one looks like it never existed.
     */

    private static SignedResultRow require(ResultDao results, UUID id) {
        SignedResultRow row = results.find(id);
        if (row == null) throw ApiException.missing();

        return row;
    }

    /**
     * @param results The results.
     * @param id A result's number.
     * @param page Which part of the list.
     * @return Its deliveries.
     */

    private static PageResponse<ReceiptResponse> findReceipts(ResultDao results, UUID id, PageRequest page) {
        return page.toResponse(results.findReceipts(id, page.getProbe(), page.offset()).stream().map(ResultService::describe).toList());
    }

    /**
     * @param row A stored result.
     * @return What was signed, or null when it no longer proves this row.
     */

    private static SignedResult readVerified(SignedResultRow row) {
        try {
            SignedResult signed = SignedResult.read(row.envelope());
            Match match = signed.match();
            // A valid envelope copied onto another row proves nothing.
            boolean belongs = row.id().equals(match.id()) && row.issuer().equals(match.issuer()) && row.ended() == match.end();
            return belongs && signed.isVerified() && match.isPlausible(System.currentTimeMillis()) ? signed : null;
        } catch (IllegalArgumentException malformed) {
            // One broken row must not hide the others.
            return null;
        }
    }

    /**
     * @param row A stored result.
     * @return It as a list shows it, without the scoreboard.
     */

    private static SignedResultResponse describe(SignedResultRow row) {
        SignedResult signed = readVerified(row);
        return new SignedResultResponse(row.id(), row.issuer(), TimeUtils.toIso(row.ended()), signed != null, describeMatch(signed), null, null, null);
    }

    /**
     * @param signed A verified result, or null.
     * @return The match in short, or null.
     */

    private static SignedMatchResponse describeMatch(SignedResult signed) {
        if (signed == null) return null;

        Match match = signed.match();
        return new SignedMatchResponse(match.isComplete(), SignedResult.FAMILY, TimeUtils.toIso(match.start()), match.map(), match.mode(), match.winner(),
                match.roster().size());
    }

    /**
     * @param signed A verified result, or null.
     * @return Its signature and scoreboard, or null.
     */

    private static SignedDetailResponse describeDetail(SignedResult signed) {
        if (signed == null) return null;

        Match match = signed.match();
        return new SignedDetailResponse(ResultConstants.RESULT_SCHEMA, signed.signature(), match.rules(), match.individual(), match.limit(), match.reason(),
                match.blue(), match.red(), match.hosts(), match.roster());
    }

    /**
     * @param receipt One sender's deliveries of a result.
     * @return They as staff see them.
     */

    private static ReceiptResponse describe(ResultReceiptRow receipt) {
        return new ReceiptResponse(receipt.source(), receipt.status(), receipt.issuer(), receipt.signature(), receipt.count(),
                TimeUtils.toIso(receipt.first()), TimeUtils.toIso(receipt.last()));
    }
}
