package com.openrac.hub.moderation.banlist;

import com.openrac.hub.database.Sql;
import com.openrac.hub.moderation.banlist.SubscriptionStore.Subscription;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;

/** Projects the verified cache into the same expiring rules as local bans and mutes. */

public final class ListPolicy {
    /**
     * Apply each issuer independently. Release or exemption can withdraw only that issuer's contribution.
     * @param sql Shared administration database.
     * @param now Policy evaluation time in Unix milliseconds.
     * @param rules Existing local rules to extend.
     * @return The fresh, unmodified subscriptions represented by these rules.
     */

    public static String append(Sql sql, long now, List<Admin.Rule> rules) {
        StringJoiner candidates = new StringJoiner(",");
        SubscriptionStore store = new SubscriptionStore(sql);
        Map<Subject, Long> decisions = new LinkedHashMap<>();
        for (Subscription source : store.all()) {
            BanList list = source.cached();
            // Transport failures cannot extend or shorten a signed deadline.
            if (list == null || list.issuedAt() * 1000 > now || list.expiresAt() * 1000 <= now) continue;

            Set<String> exempt = Set.copyOf(store.exceptions(source.issuer()));
            long deadline = Eligibility.candidate(source, list, !exempt.isEmpty());
            // An empty signed snapshot is still a current subscription.
            if (deadline > now) candidates.add(source.issuer() + "=" + source.publicKey() + "@" + deadline);

            for (BanList.Entry entry : list.entries()) {
                long until = entry.deadline(list.expiresAt());
                if (entry.revoked() || until <= now || exempt.contains(entry.account())) continue;

                decisions.merge(new Subject(entry.account(), entry.action()), until, Math::max);
            }
        }
        if (decisions.isEmpty()) return candidates.toString();

        // Token verification knows only the account's hub-local id.
        List<String> roots = decisions.keySet().stream().map(Subject::root).distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(roots.size(), "?"));
        Map<String, Long> accounts = sql.queryAll("SELECT player_key, id FROM accounts WHERE player_key IN (" + placeholders + ")",
                row -> Map.entry(row.getString(1), row.getLong(2)), roots.toArray()).stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        decisions.forEach((subject, until) -> {
            rules.add(subject.rule("PLAYER_KEY:" + subject.root, until));
            Long id = accounts.get(subject.root);
            // Unnamed and remote accounts are still covered by their roots.
            if (id != null) rules.add(subject.rule("ACCOUNT:" + id, until));
        });
        return candidates.toString();
    }

    /** Keep chat, voice and admission deadlines independent even for one account. */

    private record Subject(String root, BanList.Action action) {
        Admin.Rule rule(String name, long until) {
            return new Admin.Rule(PlayerKeys.hash(name), until, action == BanList.Action.BAN, action == BanList.Action.MUTE_CHAT, action == BanList.Action.MUTE_VOICE);
        }
    }
}
