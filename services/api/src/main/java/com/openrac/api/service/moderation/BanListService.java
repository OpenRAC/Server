package com.openrac.api.service.moderation;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.moderation.BanListEntryResponse;
import com.openrac.api.model.message.moderation.BanListResponse;
import com.openrac.api.model.request.BanListRequest;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.moderation.BanList;
import com.openrac.common.moderation.BanListSubscriptions;
import com.openrac.common.moderation.Eligibility;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Follows ban lists other networks publish, with local exceptions.
 */

public final class BanListService {
    private static final String REVOKED = "REVOKED";
    private static final String FRESH = "FRESH";

    /**
     * @param sql The request's transaction.
     * @param role The operator's role.
     * @return Every list this network follows.
     */

    public List<BanListResponse> getLists(Sql sql, Role role) {
        BanListSubscriptions lists = new BanListSubscriptions(sql);
        return lists.findAll().stream().map(list -> describe(lists, list, role)).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param issuer A list's publisher.
     * @param role The operator's role.
     * @return How current the list is, and whether it counts.
     */

    public BanListResponse getStatus(Sql sql, String issuer, Role role) {
        BanListSubscriptions lists = new BanListSubscriptions(sql);
        return describe(lists, find(lists, issuer), role);
    }

    /**
     * @param sql The request's transaction.
     * @param issuer A list's publisher.
     * @return Its entries, with what this network makes of each.
     */

    public List<BanListEntryResponse> getEntries(Sql sql, String issuer) {
        BanListSubscriptions lists = new BanListSubscriptions(sql);
        BanList list = BanListSubscriptions.readCached(find(lists, issuer));
        // Nothing was fetched yet.
        if (list == null) return List.of();

        Set<String> exceptions = Set.copyOf(lists.findExceptions(issuer));
        long now = System.currentTimeMillis();
        return list.entries().stream().map(entry -> describe(list, entry, exceptions.contains(entry.account()), now)).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param issuer A list's publisher.
     * @return The player keys the list does not apply to here.
     */

    public List<String> getExceptions(Sql sql, String issuer) {
        BanListSubscriptions lists = new BanListSubscriptions(sql);
        return lists.findExceptions(find(lists, issuer).issuer());
    }

    /**
     * @param sql The request's transaction.
     * @param request The list to follow.
     */

    public void add(Sql sql, BanListRequest request) {
        requireChange(() -> new BanListSubscriptions(sql).add(request.issuer(), request.url(), request.publicKey()));
    }

    /**
     * @param sql The request's transaction.
     * @param issuer The publisher of a list to stop following.
     */

    public void remove(Sql sql, String issuer) {
        BanListSubscriptions lists = new BanListSubscriptions(sql);
        find(lists, issuer);
        lists.remove(issuer);
    }

    /**
     * @param sql The request's transaction.
     * @param issuer A list's publisher.
     * @return The key its lists must be signed with.
     */

    public String getPublicKey(Sql sql, String issuer) {
        return find(new BanListSubscriptions(sql), issuer).publicKey();
    }

    /**
     * Trusts another key for a list from now on.
     * @param sql The request's transaction.
     * @param issuer The list's publisher.
     * @param publicKey The new key.
     */

    public void rotate(Sql sql, String issuer, String publicKey) {
        BanListSubscriptions lists = new BanListSubscriptions(sql);
        SubscriptionRow list = find(lists, issuer);
        requireChange(() -> lists.rotate(list, publicKey));
    }

    /**
     * Never trusts a key again, whoever uses it.
     * @param sql The request's transaction.
     * @param publicKey The key.
     */

    public void revokeKey(Sql sql, String publicKey) {
        requireChange(() -> new BanListSubscriptions(sql).revoke(publicKey, System.currentTimeMillis()));
    }

    /**
     * @param sql The request's transaction.
     * @param issuer A list's publisher.
     * @param playerKey A player on it.
     * @param excepted Whether the list no longer applies to the player here.
     */

    public void setException(Sql sql, String issuer, String playerKey, boolean excepted) {
        BanListSubscriptions lists = new BanListSubscriptions(sql);
        find(lists, issuer);
        requireChange(() -> lists.setException(issuer, playerKey, excepted));
    }

    /**
     * @param lists The lists.
     * @param issuer A list's publisher.
     * @return The list.
     */

    private static SubscriptionRow find(BanListSubscriptions lists, String issuer) {
        SubscriptionRow list = lists.find(issuer);
        if (list == null) throw ApiException.missing();

        return list;
    }

    /**
     * Keeps database details and publishers' answers out of errors.
     * @param change What to change. False means the lists already say otherwise.
     */

    private static void requireChange(BooleanSupplier change) {
        try {
            if (!change.getAsBoolean()) throw new ApiException(409, "BAN_LIST_CONFLICT", "Check the subscription, key, exception and list limit.");
        } catch (IllegalArgumentException invalid) {
            throw ApiException.invalid();
        }
    }

    /**
     * @param lists The lists.
     * @param source A list this network follows.
     * @param role The operator's role. Only owners see where it is published.
     * @return Its state.
     */

    private static BanListResponse describe(BanListSubscriptions lists, SubscriptionRow source, Role role) {
        long now = System.currentTimeMillis();
        BanList list = BanListSubscriptions.readCached(source);
        int exceptions = lists.findExceptions(source.issuer()).size();
        String state = getState(source, list, now);
        boolean stale = !state.equals(FRESH);
        boolean eligible = !stale && Eligibility.getCandidateDeadline(source, list, exceptions != 0) > now
                && Eligibility.isApproved(source.issuer(), source.publicKey());

        return new BanListResponse(source.issuer(), role.allows(Role.Permission.SETTINGS) ? source.url() : null, source.publicKey(), source.serial(),
                state, source.outcome(), stale, eligible, TimeUtils.toOptionalIso(source.lastFetch()), TimeUtils.toOptionalIso(source.lastSuccess()),
                list == null ? null : TimeUtils.toOptionalIso(toMillis(list.issuedAt())),
                list == null ? null : TimeUtils.toOptionalIso(toMillis(list.expiresAt())), list == null ? 0 : list.entries().size(), exceptions);
    }

    /**
     * @param source A list this network follows.
     * @param list Its last accepted edition, or null.
     * @param now The current time in milliseconds.
     * @return REVOKED, PENDING, INVALID, EXPIRED, STALE or FRESH.
     */

    private static String getState(SubscriptionRow source, BanList list, long now) {
        if (source.outcome().equals(REVOKED)) return REVOKED;
        if (list == null) return source.document() == null ? "PENDING" : "INVALID";
        if (toMillis(list.expiresAt()) <= now) return "EXPIRED";

        return toMillis(list.issuedAt()) <= now && BanListSubscriptions.getFreshDeadline(source, list) > now ? FRESH : "STALE";
    }

    /**
     * @param list The list's last accepted edition.
     * @param entry One of its entries.
     * @param excepted Whether it does not apply here.
     * @param now The current time in milliseconds.
     * @return The entry. Another list may still restrict the same player.
     */

    private static BanListEntryResponse describe(BanList list, BanList.Entry entry, boolean excepted, long now) {
        long until = entry.getDeadline(list.expiresAt());
        boolean active = toMillis(list.issuedAt()) <= now && now < until && !entry.revoked() && !excepted;
        return new BanListEntryResponse(entry.account(), entry.action(), entry.reason(), TimeUtils.toOptionalIso(toMillis(entry.startsAt())),
                entry.duration(), TimeUtils.toOptionalIso(until), entry.appeal(), entry.revoked(), excepted, active);
    }

    /**
     * @param seconds A time as lists spell it.
     * @return It in milliseconds.
     */

    private static long toMillis(long seconds) {
        return Duration.ofSeconds(seconds).toMillis();
    }
}
