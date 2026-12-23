package com.openrac.api;

import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.IpPrefix;
import com.openrac.net.packets.model.Roles;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Mutations serialize on the same operator row as panel and CLI changes. */
final class AdminService {
    static final long DAY = 86_400_000L;

    static void target(Sql tx, Auth.Principal actor, long target) {
        target(tx, actor, target, null);
    }

    private static Role operator(Sql tx, long account) {
        return tx.queryOne("""
                SELECT r.role_name FROM admin_roles r LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE r.account_id = ? AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                """, row -> Role.valueOf(row.getString(1)), account, System.currentTimeMillis());
    }

    /** A hub-wide sanction affects every region. A room kick checks only the region hosting that room. */
    static void target(Sql tx, Auth.Principal actor, long target, String scope) {
        if (target <= 0) return;
        Role role = operator(tx, target);
        if (target == actor.id() || role != null && role.compareTo(actor.role()) >= 0) throw Problem.forbidden();
        // A global change must respect every existing regional grant.
        Roles protectedRole = scope == null ? tx.queryAll("SELECT role_name FROM server_roles WHERE account_id = ?",
                row -> Roles.valueOf(row.getString(1)), target).stream().reduce(Roles.PLAYER, Roles::strongest) : grant(tx, scope, target);
        if (protectedRole != Roles.PLAYER && Role.valueOf(protectedRole.name()).compareTo(actor.role()) >= 0) throw Problem.forbidden();
    }

    static Roles grant(Sql tx, String scope, long account) {
        Roles role = tx.queryOne("SELECT role_name FROM server_roles WHERE server_scope = ? AND account_id = ?",
                row -> Roles.valueOf(row.getString(1)), scope, account);
        Roles durable = role == null ? Roles.PLAYER : role;
        // The hub accepts game submissions only from official registrations.
        Roles website = tx.queryOne("""
                SELECT r.role_name, p.scopes FROM staff_policy p JOIN admin_roles r ON r.account_id = p.account_id
                WHERE p.account_id = ? AND (p.expires = 0 OR p.expires > ?) AND r.role_name <> 'VIEWER'
                """, row -> {
            String scopes = row.getString(2);
            if (!scopes.isEmpty() && !List.of(scopes.split(",")).contains(scope)) return Roles.PLAYER;

            return Roles.valueOf(row.getString(1));
        }, account, System.currentTimeMillis());
        return website == null ? durable : durable.strongest(website);
    }

    static void assign(Sql tx, String scope, long account, Roles next) {
        if (!PlayerKeys.valid(scope) || account <= 0 || next == Roles.HOST || next == Roles.CREATOR) throw Problem.invalid();
        Moderation.requirePlayer(tx, account);
        tx.update("DELETE FROM server_roles WHERE server_scope = ? AND account_id = ?", scope, account);
        if (next != Roles.PLAYER) tx.update("INSERT INTO server_roles VALUES (?, ?, ?)", scope, account, next.name());
    }

    static Object roles(Sql tx, Input input, Auth.Principal actor) {
        actor.role().require(Role.Permission.MANAGE_ADMINS);
        if (input.method.equals("GET")) return input.page(tx.queryAll("SELECT * FROM server_roles ORDER BY server_scope, account_id",
                row -> Map.of("scope", row.getString(1), "account", row.getLong(2), "role", row.getString(3))));
        input.fields("scope", "account", "role");
        String scope = input.text("scope", 64);
        long id = Input.id(input.body.has("account") && input.body.get("account").isJsonPrimitive() ? input.body.get("account").getAsString() : "");
        if (id == actor.id()) throw Problem.forbidden();
        input.target = scope + "/" + id;
        input.reason = input.text("role", 9);
        Roles role = switch (input.reason) {
            case "owner" -> Roles.OWNER;
            case "admin" -> Roles.ADMIN;
            case "moderator" -> Roles.MODERATOR;
            case "player" -> Roles.PLAYER;
            default -> throw Problem.invalid();
        };
        assign(tx, scope, id, role);
        if (role != Roles.PLAYER) input.retained = id;

        return Map.of("ok", true);
    }

    /** The hub supplies the authenticated scope. Revalidate durable ranks in the write transaction. */
    static String accept(Sql sql, Admin.Submission submission, long now) {
        Admin.GameAction a = submission.action();
        String scope = submission.scope();
        String[] result = new String[1];
        sql.transaction(tx -> {
            Operators.lock(tx);
            String key = scope + "/" + a.id();
            result[0] = tx.queryOne("SELECT result FROM game_actions WHERE id = ?", row -> row.getString(1), key);
            if (result[0] != null) return;
            try {
                result[0] = apply(tx, scope, a, now);
            } catch (Problem problem) {
                result[0] = problem.code;
            }
            tx.update("INSERT INTO game_actions VALUES (?, ?, ?)", key, now, result[0]);
            String actor = a.actor() > 0 ? Long.toString(a.actor()) : "guest-" + a.session();
            String target = a.target() > 0 ? Long.toString(a.target()) : "guest-" + a.member();
            String action = a.operation() == Admin.Operation.LOCAL_AUDIT ? "REGION_" + a.subject() : a.operation().name();
            Operators.audit(tx, actor, action, target, scope + "/" + a.room() + " " + a.reason(), result[0], "");
        });
        return result[0];
    }

    private static Roles rank(Sql tx, String scope, long id, Roles transientRole) {
        return Roles.resolve(grant(tx, scope, id), transientRole == Roles.CREATOR, transientRole == Roles.HOST);
    }

    private static String apply(Sql tx, String scope, Admin.GameAction a, long now) {
        // These decisions already ran at the authenticated region.
        if (a.operation() == Admin.Operation.LOCAL_AUDIT) {
            if (!a.subject().matches("[A-Z_]{1,24}")) throw Problem.invalid();

            return "OK";
        }

        Roles actor = rank(tx, scope, a.actor(), a.role());
        Roles target = rank(tx, scope, a.target(), a.targetRole());
        if (a.reason().isBlank() || a.reason().getBytes(StandardCharsets.UTF_8).length > NetworkConstants.ACTION_REASON_BYTES || a.reason().chars().anyMatch(Character::isISOControl)) throw Problem.invalid();
        if (!PlayerKeys.valid(scope) || !a.decision().equals("OK") || !actor.permits(a.operation(), target,
                a.session() == a.member() || a.actor() != 0 && a.actor() == a.target())) throw Problem.forbidden();
        String id = UUID.randomUUID().toString();
        if (a.operation() == Admin.Operation.REPORT) {
            if (a.evidence().size() > NetworkConstants.MAX_EVIDENCE) throw Problem.invalid();
            for (Admin.Evidence evidence : a.evidence())
                if (!PlayerKeys.hash(evidence.record()).equals(evidence.digest())) throw Problem.invalid();
            String evidence = Router.json.toJson(a.evidence());
            if (evidence.getBytes(StandardCharsets.UTF_8).length > NetworkConstants.EVIDENCE_BYTES) throw Problem.invalid();
            String reporter = a.actor() == 0 ? "guest-" + a.session() : Long.toString(a.actor());
            String subject = a.target() == 0 ? "guest-" + a.member() : Long.toString(a.target());
            String fingerprint = PlayerKeys.hash(scope + "/" + reporter + "/" + subject + "/" + a.reason() + "/" + evidence);
            if (tx.queryOne("SELECT id FROM player_reports WHERE fingerprint = ?", row -> row.getString(1), fingerprint) != null) return "DUPLICATE";
            tx.update("INSERT INTO player_reports VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, scope, a.actor(), a.target(),
                    a.session(), a.member(), a.room(), a.reason(), now, evidence, fingerprint);
            return "OK";
        }
        // Legacy panel-only operators retain protection against lower ranks.
        if (a.target() > 0 && a.operation() != Admin.Operation.GRANT && a.operation() != Admin.Operation.REVOKE) {
            Role panel = operator(tx, a.target());
            if (panel != null && panel.allows(Role.Permission.KICK) && Roles.valueOf(panel.name()).rank() >= actor.rank()) throw Problem.forbidden();
        }
        if (a.operation() == Admin.Operation.KICK) return "OK";
        if (a.actor() <= 0 || a.duration() < 0) throw Problem.forbidden();
        // A crafted game request cannot turn a temporary ban into permanent.
        if (actor == Roles.MODERATOR && (a.duration() == 0 || a.duration() > NetworkConstants.ACTION_MAX_SECONDS)) throw Problem.forbidden();

        long expires = a.duration() == 0 ? Long.MAX_VALUE : now + a.duration() * 1000L;
        switch (a.operation()) {
            case GRANT, REVOKE -> assign(tx, scope, a.target(), a.operation() == Admin.Operation.GRANT ? Roles.ADMIN : Roles.PLAYER);
            case MUTE_CHAT, MUTE_VOICE -> {
                if (a.target() <= 0) throw Problem.invalid();
                Moderation.mute(tx, id, a.target(), a.operation() == Admin.Operation.MUTE_CHAT, a.operation() == Admin.Operation.MUTE_VOICE,
                        a.reason(), a.actor(), now, expires, scope);
            }
            case BAN_DEVICE, BAN_KEY, BAN_PREFIX -> {
                String type = switch (a.operation()) {
                    case BAN_DEVICE -> "DEVICE";
                    case BAN_KEY -> "PLAYER_KEY";
                    default -> "IP_PREFIX";
                };
                if (type.equals("IP_PREFIX")) {
                    if (actor != Roles.OWNER || !a.subject().matches(".+/(24|64)")) throw Problem.forbidden();
                    try {
                        if (!IpPrefix.canonical(a.subject()).equals(a.subject())) throw Problem.invalid();
                    } catch (IllegalArgumentException invalid) {
                        throw Problem.invalid();
                    }
                } else if (!PlayerKeys.valid(a.subject())) throw Problem.invalid();
                Moderation.ban(tx, id, type, a.subject(), a.reason(), a.actor(), now, expires, scope);
                // Shared networks and devices do not establish ownership of a sanction.
                if (a.target() > 0) tx.update("INSERT INTO sanction_accounts VALUES (?, ?)", id, a.target());
            }
            default -> throw Problem.invalid();
        }
        return "OK";
    }

    /** Successful decisions remain in the indexed audit beyond the evidence window. */

    private static final String REPORTS = """
            SELECT p.*, a.action AS decision FROM player_reports p LEFT JOIN admin_audit a
            ON a.target = p.id AND a.action IN ('REPORT_ACCEPT', 'REPORT_DISMISS') AND a.result = 'OK'
            WHERE p.issued > ?
            """;

    /** Evidence reads are privileged even when a report has already closed. */

    static Object reports(Sql tx, Input input, Auth.Principal actor) {
        actor.role().require(Role.Permission.KICK);
        input.reveal = true;
        Operators.Policy policy = Operators.policy(tx, actor.id());
        String filter = policy.global() ? "" : " AND p.server_scope IN (" + String.join(",", java.util.Collections.nCopies(policy.selected().size(), "?")) + ")";
        List<Object> values = new java.util.ArrayList<>();
        values.add(System.currentTimeMillis() - 90 * DAY);
        values.addAll(policy.selected());
        values.add(input.limit() + 1);
        values.add(input.offset());
        return input.slice(tx.queryAll(REPORTS + filter + " ORDER BY CASE WHEN a.action IS NULL THEN 0 ELSE 1 END, p.issued DESC, p.id LIMIT ? OFFSET ?",
                row -> Map.ofEntries(Map.entry("id", row.getString("id")), Map.entry("scope", row.getString("server_scope")),
                        Map.entry("reporter", row.getLong("reporter")), Map.entry("subject", row.getLong("subject")),
                        Map.entry("reporterSession", row.getInt("reporter_session")), Map.entry("subjectSession", row.getInt("subject_session")),
                        Map.entry("room", row.getString("room")), Map.entry("reason", row.getString("reason")),
                        Map.entry("issuedAt", Dashboard.iso(row.getLong("issued"))),
                        Map.entry("status", java.util.Objects.toString(row.getString("decision"), "PENDING")),
                        Map.entry("evidence", Router.json.fromJson(row.getString("evidence"), Admin.Evidence[].class))),
                values.toArray()));
    }

    /** The router serializes review and audit together. Sanctions require separate decisions. */

    static Object review(Sql tx, Input input, Auth.Principal actor) {
        actor.role().require(Role.Permission.PERSONAL_DATA);
        input.fields("decision", "reason");
        input.reason = input.text("reason", 512);
        String action = switch (input.text("decision", 7)) {
            case "accept" -> "REPORT_ACCEPT";
            case "dismiss" -> "REPORT_DISMISS";
            default -> throw Problem.invalid();
        };
        String status = tx.queryOne(REPORTS + " AND p.id = ?", row -> {
            Operators.policy(tx, actor.id()).require(row.getString("server_scope"));
            // A party to the report cannot review it.
            if (row.getLong("subject") == actor.id() || row.getLong("reporter") == actor.id()) throw Problem.forbidden();

            return java.util.Objects.toString(row.getString("decision"), "PENDING");
        }, System.currentTimeMillis() - 90 * DAY, input.target);
        if (status == null) throw Problem.missing();
        if (!status.equals("PENDING")) throw new Problem(409, "ALREADY_REVIEWED", "Another admin reviewed this report.");

        input.action = action;
        return Map.of("status", action);
    }

    /** Staff may transcribe appeals for banned players without granting game or panel access. */
    static Object appeals(Sql tx, Input input, Auth.Principal actor) {
        actor.role().require(Role.Permission.BAN);
        if (input.method.equals("GET")) return input.slice(tx.queryAll("""
                SELECT * FROM ban_appeals UNION ALL SELECT * FROM player_appeals ORDER BY issued DESC, id LIMIT ? OFFSET ?
                """,
                row -> Map.of("id", row.getString("id"), "ban", row.getString("ban_id"), "actor", row.getLong("actor"),
                        "message", row.getString("message"), "issuedAt", Dashboard.iso(row.getLong("issued")),
                        "decision", row.getString("decision") == null ? "" : row.getString("decision")), input.limit() + 1, input.offset()));
        long now = System.currentTimeMillis();
        if (input.body.has("ban")) {
            input.fields("ban", "message");
            input.target = input.text("ban", 36);
            if (tx.queryOne("SELECT id FROM bans WHERE id = ? AND revoked IS NULL", row -> row.getString(1), input.target) == null) throw Problem.missing();
            String id = UUID.randomUUID().toString();
            tx.update("INSERT INTO ban_appeals VALUES (?, ?, ?, ?, ?, NULL, NULL, NULL)", id, input.target, actor.id(), now, input.text("message", 1024));
            return Map.of("id", id);
        }
        input.fields("id", "accept", "reason");
        actor.role().require(Role.Permission.BAN_PERMANENT);
        input.target = input.text("id", 36);
        input.reason = input.text("reason", 512);
        String table = tx.queryOne("SELECT id FROM player_appeals WHERE id = ?", row -> row.getString(1), input.target) == null
                ? "ban_appeals" : "player_appeals";
        String ban = tx.queryOne("SELECT ban_id FROM " + table + " WHERE id = ? AND decided IS NULL", row -> row.getString(1), input.target);
        if (ban == null) throw Problem.missing();
        if (!input.body.has("accept")) throw Problem.invalid();
        boolean accept = input.flag("accept", false);
        tx.update("UPDATE " + table + " SET decision = ?, decided = ?, reviewer = ? WHERE id = ?",
                (accept ? "ACCEPT " : "DENY ") + input.reason, now, actor.id(), input.target);
        // An accepted appeal may lift either type of restriction.
        if (accept) {
            tx.update("UPDATE bans SET revoked = ? WHERE id = ? AND revoked IS NULL", now, ban);
            tx.update("UPDATE mutes SET expires = ? WHERE id = ? AND expires > ?", now, ban, now);
        }
        return Map.of("ok", true);
    }

    static void expire(Sql sql, long now) {
        sql.update("DELETE FROM player_reports WHERE issued <= ?", now - 90 * DAY);
        sql.update("DELETE FROM game_actions WHERE happened <= ?", now - 365 * DAY);
    }
}
