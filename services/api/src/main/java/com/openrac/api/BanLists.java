package com.openrac.api;

import com.openrac.hub.database.Sql;
import com.openrac.hub.moderation.banlist.BanList;
import com.openrac.hub.moderation.banlist.Eligibility;
import com.openrac.hub.moderation.banlist.SubscriptionStore;
import com.openrac.hub.moderation.banlist.SubscriptionStore.Subscription;
import com.openrac.identity.PlayerKeys;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Admin API adapter. Every edit shares the router's owner check, write lock, audit and policy refresh. */

final class BanLists {
    static Object dispatch(Input input, Sql sql, Role role) {
        role.require(input.mutation ? Role.Permission.SETTINGS : Role.Permission.READ);
        SubscriptionStore store = new SubscriptionStore(sql);
        long now = System.currentTimeMillis();
        if (input.action.equals("BAN_LIST_SUBSCRIPTIONS"))
            return input.page(store.all().stream().map(source -> status(store, source, role, now)).toList());

        if (input.mutation) input.reason = input.text("reason", 512);
        try {
            if (input.action.equals("BAN_LIST_ADD")) {
                input.fields("issuer", "url", "publicKey", "reason");
                String issuer = input.text("issuer", 64);
                String key = key(input, "publicKey");
                if (!BanList.validIssuer(issuer)) throw Problem.invalid();

                input.target = issuer;
                input.reason = key + " " + input.reason;
                return changed(store.add(issuer, input.text("url", 1024), key));
            }
            if (input.action.equals("BAN_LIST_REVOKE")) {
                input.fields("publicKey", "reason");
                String key = key(input, "publicKey");

                input.target = key;
                return changed(store.revoke(key, now));
            }

            Subscription source = store.find(input.target);
            if (source == null) throw Problem.missing();

            return switch (input.action) {
                case "BAN_LIST_STATUS" -> status(store, source, role, now);
                case "BAN_LIST_PREVIEW" -> preview(input, store, source, now);
                case "BAN_LIST_EXCEPTIONS" -> input.page(store.exceptions(input.target));
                case "BAN_LIST_EXEMPT", "BAN_LIST_RESTORE" -> {
                    input.fields("account", "reason");
                    String root = key(input, "account");

                    input.reason = root + " " + input.reason;
                    yield changed(store.exception(input.target, root, input.method.equals("POST")));
                }
                case "BAN_LIST_ROTATE" -> {
                    input.fields("publicKey", "reason");
                    String key = key(input, "publicKey");

                    input.reason = source.publicKey() + " -> " + key + " " + input.reason;
                    yield changed(store.rotate(source, key));
                }
                case "BAN_LIST_REMOVE" -> {
                    input.fields("reason");
                    store.remove(input.target);
                    yield Map.of("ok", true);
                }
                default -> throw Problem.missing();
            };
        } catch (IllegalArgumentException invalid) {
            throw Problem.invalid();
        }
    }

    /** The API accepts raw lower-case public keys only. */

    private static String key(Input input, String field) {
        String key = input.text(field, 64);
        if (!PlayerKeys.valid(key)) throw Problem.invalid();

        return key;
    }

    /** Keep database details and publisher response bodies out of errors. */

    private static Object changed(boolean ok) {
        if (!ok) throw new Problem(409, "BAN_LIST_CONFLICT", "Check the subscription, key, exception and list limit.");

        return Map.of("ok", true);
    }

    /** Do not return publisher addresses to readers of the public key and freshness summary. */

    private static Status status(SubscriptionStore store, Subscription source, Role role, long now) {
        BanList list = source.cached();
        int exceptions = store.exceptions(source.issuer()).size();
        String state;
        if (source.outcome().equals("REVOKED")) state = "REVOKED";
        else if (list == null) state = source.document() == null ? "PENDING" : "INVALID";
        else if (list.expiresAt() * 1000 <= now) state = "EXPIRED";
        else state = list.issuedAt() * 1000 <= now && source.freshUntil(list) > now ? "FRESH" : "STALE";

        boolean stale = !state.equals("FRESH");
        boolean eligible = !stale && Eligibility.candidate(source, list, exceptions != 0) > now && Eligibility.approved(source.issuer(), source.publicKey());
        return new Status(source.issuer(), role.allows(Role.Permission.SETTINGS) ? source.url() : null, source.publicKey(), source.serial(), state,
                source.outcome(), stale, eligible, time(source.lastFetch()), time(source.lastSuccess()), list == null ? null : time(list.issuedAt() * 1000),
                list == null ? null : time(list.expiresAt() * 1000), list == null ? 0 : list.entries().size(), exceptions);
    }

    /** Explain this issuer's contribution, even when another feed still restricts the same player. */

    private static Object preview(Input input, SubscriptionStore store, Subscription source, long now) {
        BanList list = source.cached();
        if (list == null) return input.page(List.of());

        Set<String> exempt = Set.copyOf(store.exceptions(source.issuer()));
        return input.page(list.entries().stream().map(entry -> {
            boolean excepted = exempt.contains(entry.account());
            long until = entry.deadline(list.expiresAt());
            boolean active = list.issuedAt() * 1000 <= now && now < until && !entry.revoked() && !excepted;
            return new Preview(entry.account(), entry.action(), entry.reason(), time(entry.startsAt() * 1000), entry.duration(), time(until),
                    entry.appeal(), entry.revoked(), excepted, active);
        }).toList());
    }

    /** Missing times are omitted until the corresponding event occurs. */

    private static String time(long millis) {
        return millis == 0 ? null : Instant.ofEpochMilli(millis).toString();
    }

    /** Fetch state and publication eligibility are separate from the signed lifetime. */

    private record Status(String issuer, String url, String publicKey, long serial, String status, String lastResult, boolean stale, boolean eligible,
                          String lastFetch, String lastSuccess, String issuedAt, String expiresAt, int entries, int exceptions) {}

    /** Signed decision with local enforcement annotations. */

    private record Preview(String account, BanList.Action action, String reason, String startsAt, long duration, String expiresAt, String appeal,
                           boolean revoked, boolean exempt, boolean active) {}
}
