package com.openrac.api;

import com.openrac.hub.database.Sql;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.indexer.Rankings;
import com.openrac.hub.stats.StatsStore.Position;
import com.openrac.net.packets.Opcodes;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Match;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reads only the signed index and its separate points ladder. */

final class Results {
    /**
     * @param input Authenticated index request.
     * @param sql API transaction.
     * @param role Current panel role.
     * @param memory Whether the hub may be co-located.
     * @return One verified ladder row, envelope or page.
     */

    static Object read(Input input, Sql sql, Role role, boolean memory) {
        role.require(Role.Permission.READ);
        // Only a co-located memory hub has a process-local index.
        Ingest index = memory ? Ingest.current() : null;
        if (input.action.equals("VERIFIED_RANKING")) return ranking(Input.id(input.target), sql, index);

        // Bound signature checks to the requested page.
        if (input.action.equals("SIGNED_RESULTS")) {
            if (index != null) {
                List<SignedResult> matches = index.results().stream()
                        .sorted(Comparator.comparingLong((SignedResult r) -> r.match().end()).reversed().thenComparing(r -> r.match().id()))
                        .skip(input.offset()).limit(input.limit() + 1L).toList();
                return input.slice(matches.stream().map(result -> describe(result.match().id(), result.match().issuer(),
                        result.match().end(), result.bytes(), false)).toList());
            }
            return input.slice(sql.queryAll("""
                    SELECT match_id, issuer, ended_ms, envelope FROM signed_results
                    ORDER BY ended_ms DESC, match_id LIMIT ? OFFSET ?
                    """, row -> describe(row.getObject(1, UUID.class), row.getString(2), row.getLong(3), row.getBytes(4), false),
                    input.limit() + 1, input.offset()));
        }

        // UUID.fromString alone accepts shortened groups.
        if (!input.target.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) throw Problem.invalid();

        UUID id = UUID.fromString(input.target);
        Map<String, Object> item;
        if (index != null) {
            SignedResult result = index.result(id);
            // Deleted records have no accessible receipts.
            if (result == null) throw Problem.missing();

            item = describe(id, result.match().issuer(), result.match().end(), result.bytes(), true);
        } else item = sql.queryOne("SELECT issuer, ended_ms, envelope FROM signed_results WHERE match_id = ?",
                row -> describe(id, row.getString(1), row.getLong(2), row.getBytes(3), true), id);

        // Tombstones must look like unknown ids.
        if (item == null) throw Problem.missing();

        Object receipts = receipts(input, id, sql, index);
        // The nested first page and continuation route have identical ordering.
        if (input.action.equals("RESULT_RECEIPTS")) return receipts;

        item.put("receipts", receipts);
        item.put("conflicts", index == null ? sql.queryOne("SELECT COUNT(*) FROM result_receipts WHERE match_id = ? AND status = 'CONFLICT'",
                row -> row.getLong(1), id) : index.deliveries(id).stream().filter(d -> d.status() == Opcodes.Receipt.CONFLICT).count());
        return item;
    }

    /**
     * @param id Indexed UUID.
     * @param issuer Indexed public issuer.
     * @param ended Indexed time.
     * @param bytes Stored envelope.
     * @param detail Include signature, hosts and player rows.
     * @return Only indexed metadata if stored bytes no longer validate.
     */

    private static Map<String, Object> describe(UUID id, String issuer, long ended, byte[] bytes, boolean detail) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", id);
        dto.put("issuer", issuer);
        dto.put("endedAt", Instant.ofEpochMilli(ended).toString());
        dto.put("verified", false);
        try {
            SignedResult result = SignedResult.read(bytes);
            Match match = result.match();
            // A valid envelope copied onto another row is still invalid.
            if (!id.equals(match.id()) || !issuer.equals(match.issuer()) || ended != match.end()
                    || !result.verified() || !match.plausible(System.currentTimeMillis())) return dto;

            dto.put("verified", true);
            dto.put("complete", match.complete());
            dto.put("game", SignedResult.FAMILY);
            dto.put("startedAt", Instant.ofEpochMilli(match.start()).toString());
            dto.put("map", match.map());
            dto.put("mode", match.mode());
            dto.put("winner", match.winner());
            dto.put("players", match.roster().size());
            // List rows omit the wide scoreboard.
            if (detail) {
                dto.put("schema", Opcodes.RESULT_SCHEMA);
                dto.put("signature", result.signature());
                dto.put("rules", match.rules());
                dto.put("individual", match.individual());
                dto.put("limit", match.limit());
                dto.put("reason", match.reason());
                dto.put("blue", match.blue());
                dto.put("red", match.red());
                dto.put("hosts", match.hosts());
                dto.put("roster", match.roster());
            }
        } catch (IllegalArgumentException malformed) {
            // A corrupt row must not hide other matches.
            return dto;
        }
        return dto;
    }

    /**
     * @param input Page parameters.
     * @param id Stored match.
     * @param sql API transaction.
     * @param index Optional memory index.
     * @return Grouped receipt attempts, including signed conflicts.
     */

    private static Object receipts(Input input, UUID id, Sql sql, Ingest index) {
        // PostgreSQL groups repeated deliveries at ingestion.
        if (index == null) return input.slice(sql.queryAll("""
                SELECT * FROM result_receipts WHERE match_id = ?
                ORDER BY last_ms DESC, signature, source, status LIMIT ? OFFSET ?
                """, row -> delivery(new Ingest.Delivery(row.getString("source"), Opcodes.Receipt.valueOf(row.getString("status")),
                        row.getString("issuer"), row.getString("signature"), row.getLong("first_ms"), row.getLong("last_ms"),
                        row.getLong("deliveries"))), id, input.limit() + 1, input.offset()));

        return input.page(index.deliveries(id).stream().sorted(Comparator.comparingLong(Ingest.Delivery::last).reversed()
                .thenComparing(Ingest.Delivery::signature).thenComparing(Ingest.Delivery::source).thenComparing(d -> d.status().name()))
                .map(Results::delivery).toList());
    }

    /**
     * @param d One signature and source.
     * @return UTC delivery window.
     */

    private static Object delivery(Ingest.Delivery d) {
        return Map.of("source", d.source(), "status", d.status(), "issuer", d.issuer(), "signature", d.signature(), "count", d.count(),
                "firstAt", Instant.ofEpochMilli(d.first()).toString(), "lastAt", Instant.ofEpochMilli(d.last()).toString());
    }

    /**
     * @param account Player id.
     * @param sql API transaction.
     * @param index Optional memory index.
     * @return Competition rank with ties on points.
     */

    private static Ranking ranking(long account, Sql sql, Ingest index) {
        Ranking result;
        if (index == null) result = sql.queryOne("""
                SELECT * FROM (SELECT *, RANK() OVER (ORDER BY points DESC) AS place, COUNT(*) OVER () AS population
                FROM verified_rankings) AS ladder WHERE account_id = ?
                """, r -> new Ranking(account, r.getInt("place"), r.getInt("population"), r.getInt("points"), r.getInt("games"),
                r.getInt("wins"), r.getInt("kills"), r.getInt("deaths"), r.getInt("suicides"), r.getInt("partials"), r.getLong("played_ms")), account);
        else synchronized (index) {
            Rankings.Rank rank = index.rank(account);
            // Legacy-only players have no verified rank.
            if (rank == null) throw Problem.missing();

            Position position = index.position(account, 0, true);
            result = new Ranking(account, position.position(), position.total(), rank.points(), rank.games(), rank.wins(),
                    rank.kills(), rank.deaths(), rank.suicides(), rank.partials(), rank.played());
        }
        // Legacy stats are never a fallback for this route.
        if (result == null) throw Problem.missing();

        return result;
    }

    /** One points row from the verified ladder. */

    private record Ranking(long account, int position, int total, int points, int games, int wins, int kills, int deaths, int suicides,
                           int partials, long playedMs) {}
}
