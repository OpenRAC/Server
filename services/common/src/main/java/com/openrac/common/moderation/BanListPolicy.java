package com.openrac.common.moderation;

import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.AccountKeyRow;
import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.database.moderation.PolicyDao;
import com.openrac.common.net.packets.model.policy.PolicyRule;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;

/**
 * What the subscribed ban lists add to the policy. Each publisher counts on its own: a release or an exception
 * takes back only what that publisher asked for.
 * @param rules The restrictions, by root key and, for accounts known here, by number.
 * @param candidates The lists behind them as comma separated issuer=key@deadline records.
 */

public record BanListPolicy(List<PolicyRule> rules, String candidates) {

    /**
     * @param sql The administration database.
     * @param now The time, in milliseconds since 1970.
     * @return What the last good copies ask for now.
     */

    public static BanListPolicy load(Sql sql, long now) {
        BanListSubscriptions subscriptions = new BanListSubscriptions(sql);
        StringJoiner candidates = new StringJoiner(",");
        Map<Subject, Decision> decisions = new LinkedHashMap<>();

        for (SubscriptionRow source : subscriptions.findAll()) {
            BanList list = BanListSubscriptions.readCached(source);

            // A failed download neither extends nor shortens a signed deadline.
            if (list == null || list.getStart() > now || list.getExpiry() <= now) continue;

            Set<String> exceptions = Set.copyOf(subscriptions.findExceptions(source.issuer()));
            long deadline = Eligibility.getCandidateDeadline(source, list, !exceptions.isEmpty());

            // A signed list without entries is still a current subscription.
            if (deadline > now) candidates.add(source.issuer() + "=" + source.publicKey() + "@" + deadline);

            collectDecisions(list, exceptions, now, decisions);
        }

        return new BanListPolicy(createRules(sql, decisions), candidates.toString());
    }

    /**
     * Adds one list's decisions. Of two about the same thing, the longer one counts.
     * @param list A current list.
     * @param exceptions The accounts it does not apply to.
     * @param now The time, in milliseconds since 1970.
     * @param decisions Where they go.
     */

    private static void collectDecisions(BanList list, Set<String> exceptions, long now, Map<Subject, Decision> decisions) {
        for (BanList.Entry entry : list.entries()) {
            long until = entry.getDeadline(list.expiresAt());

            // Taken back, over, or not applied here.
            if (entry.revoked() || until <= now || exceptions.contains(entry.account())) continue;

            decisions.merge(new Subject(entry.account(), entry.action()), new Decision(until, list.issuer(), entry.reason(), entry.appeal()),
                    (left, right) -> left.until >= right.until ? left : right);
        }
    }

    /**
     * @param sql The administration database.
     * @param decisions What the lists ask for.
     * @return The rules, by root key and by number. A login token names only the number.
     */

    private static List<PolicyRule> createRules(Sql sql, Map<Subject, Decision> decisions) {
        List<String> roots = decisions.keySet().stream().map(Subject::root).distinct().toList();
        Map<String, Long> accounts = new PolicyDao(sql).findAccounts(roots).stream()
                .collect(Collectors.toMap(AccountKeyRow::playerKey, AccountKeyRow::account));
        List<PolicyRule> rules = new ArrayList<>();

        decisions.forEach((subject, decision) -> {
            Long account = accounts.get(subject.root);

            rules.add(subject.createRule("PLAYER_KEY:" + subject.root, decision));

            // The root alone covers players without an account here.
            if (account != null) rules.add(subject.createRule("ACCOUNT:" + account, decision));
        });

        return rules;
    }

    /**
     * Whom a decision hits, and how. Chat, voice and bans keep their own deadlines.
     */

    private record Subject(String root, BanList.Action action) {

        /**
         * @param name The player as the policy names it.
         * @param decision What was decided.
         * @return The restriction for every region.
         */

        private PolicyRule createRule(String name, Decision decision) {
            return new PolicyRule(PlayerKeys.hash(name), decision.until, action == BanList.Action.BAN, action == BanList.Action.MUTE_CHAT,
                    action == BanList.Action.MUTE_VOICE, "", 0, decision.issuer, decision.reason, decision.appeal);
        }
    }

    /**
     * Until when, by whom and why.
     */

    private record Decision(long until, String issuer, String reason, String appeal) {}
}
