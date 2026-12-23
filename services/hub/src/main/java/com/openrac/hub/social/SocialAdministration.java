package com.openrac.hub.social;

import com.openrac.common.net.packets.model.social.ClanSummary;
import com.openrac.common.net.packets.model.social.RecoverySummary;
import com.openrac.common.net.packets.model.social.SocialReply;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Clan;
import com.openrac.hub.social.model.RecoveryMethod;
import com.openrac.hub.system.constants.DirectoryConstants;
import com.openrac.hub.system.constants.SocialConstants;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * An operator's view of the homes: clan metadata, recovery decisions and replication health, never
 * a contact list or an inbox.
 */

final class SocialAdministration {
    private final HomeStore store;
    private final NameLog log;
    private final Clans clans;
    private final MirrorQueue mirrors;
    private final Supplier<HomeTransaction> transactions;

    /**
     * @param homes The homes and everything that acts on them.
     */

    SocialAdministration(SocialHomes homes) {
        store = homes.getStore();
        log = homes.getLog();
        clans = homes.getClans();
        mirrors = homes.getMirrors();
        transactions = homes::createTransaction;
    }

    /**
     * Runs one bounded, authenticated request.
     * @param request The operation.
     * @param now Epoch second.
     * @return Its page, or the outcome.
     */

    SocialReply handle(SocialRequest request, long now) {
        Refusal.INVALID.unless(request.offset() >= 0 && request.limit() >= 1 && request.limit() <= SocialConstants.MAX_PAGE);

        return switch (request.operation()) {
            case CLANS -> listClans(store.getClanHomes().stream().map(HomeState::getClan).sorted(Comparator.comparingLong(Clan::id))
                    .skip(request.offset()).limit(request.limit()));
            case CLAN -> listClans(Stream.of(clans.find(request.id())));
            case CLEAR_NOTICE, REMOVE_MEMBER, DISBAND -> moderate(request);
            case RECOVERIES -> listRecoveries(getRecoveries(now).skip(request.offset()).limit(request.limit()));
            case RECOVERY -> {
                RecoverySummary recovery = createRecovery(log.find(request.id()), now);

                Refusal.MISSING.unless(recovery != null);
                yield listRecoveries(Stream.of(recovery));
            }
            case MIRRORS -> new SocialReply("OK", List.of(), List.of(), mirrors.getSummaries(request.offset(), request.limit()));
            // The directory orders this one in its own log.
            case CANCEL_RECOVERY -> throw Refusal.INVALID.create();
        };
    }

    /**
     * Changes a clan the operator reviewed.
     * @param request The operation and the clan's reviewed revision.
     * @return Success, after updating every affected home.
     */

    private SocialReply moderate(SocialRequest request) {
        Clan clan = clans.find(request.id());

        Refusal.STALE.unless(clan.revision() == request.revision());
        HomeTransaction transaction = transactions.get();

        switch (request.operation()) {
            case CLEAR_NOTICE -> clans.clearNotice(transaction, clan);
            case DISBAND -> clans.disband(transaction, clan);
            case REMOVE_MEMBER -> {
                // Disbanding a one-member clan requires the explicit operation.
                Refusal.STALE.unless(clan.members().size() > 1);
                clans.remove(transaction, log.find(request.member()).root(), clan);
            }
            default -> throw Refusal.INVALID.create();
        }

        transaction.commit();

        return new SocialReply("OK");
    }

    /**
     * @param page Clans.
     * @return Their public account ids, without home keys or invitations.
     */

    private SocialReply listClans(Stream<Clan> page) {
        return new SocialReply("OK", page.map(clan -> new ClanSummary(clan.id(), clan.name(), clan.revision(), log.find(clan.leader()).id(),
                clan.members().stream().map(root -> log.find(root).id()).toList(), clan.messageId(), clan.message())).toList(), List.of(), List.of());
    }

    /**
     * @param page Recoveries.
     * @return The reply that lists them.
     */

    private static SocialReply listRecoveries(Stream<RecoverySummary> page) {
        return new SocialReply("OK", List.of(), page.toList(), List.of());
    }

    /**
     * @param now Epoch second.
     * @return Every home's open or vetoed recovery, by account.
     */

    private Stream<RecoverySummary> getRecoveries(long now) {
        return store.getRoots().stream().filter(root -> !store.get(root).getDecision().isEmpty())
                .map(root -> createRecovery(log.getProfile(root), now)).filter(Objects::nonNull)
                .sorted(Comparator.comparingLong(RecoverySummary::account));
    }

    /**
     * @param account An identity.
     * @param now Epoch second.
     * @return Its waiting request or most recent veto, or null.
     */

    private RecoverySummary createRecovery(Profile account, long now) {
        long ready = account.waitState().ready();
        long blocked = account.waitState().blocked();

        // Neither deleted profiles nor completed waits belong here.
        if (account.deleted() || account.id() <= 0 || ready == 0 && blocked == 0) return null;

        RecoveryMethod method = store.getOrEmpty(account.root()).getRecoveryMethod();
        String waiting = now >= ready ? "READY" : "WAITING";

        // The veto remains inspectable after its protection window expires.
        return new RecoverySummary(account.id(), account.version(), ready > 0 ? waiting : "VETOED", method.name(), method.getApprovals(),
                format(ready, 0), format(blocked, DirectoryConstants.RECOVERY_BLOCK_SECONDS), format(blocked, 0));
    }

    /**
     * @param second An epoch second, or 0.
     * @param earlier How many seconds before it to name.
     * @return The time for the operator, or null.
     */

    private static String format(long second, long earlier) {
        return second == 0 ? null : Instant.ofEpochSecond(second - earlier).toString();
    }
}
