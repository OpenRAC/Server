package com.openrac.api.service.moderation;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.moderation.BanTarget;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.service.staff.ServerRoleService;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.database.Sql;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.moderation.BanDao;
import com.openrac.common.database.moderation.BanRow;
import com.openrac.common.database.moderation.GameActionDao;
import com.openrac.common.database.moderation.MuteDao;
import com.openrac.common.database.moderation.MuteRow;
import com.openrac.common.database.moderation.ReportDao;
import com.openrac.common.database.moderation.ReportRow;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.system.constants.SanctionConstants;
import com.openrac.common.utils.IpPrefix;
import com.openrac.common.utils.auth.PlayerKeys;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * Decides what players ask for from inside the game: reports, kicks, mutes, bans and roles. The hub
 * vouches for the server, never for the rank the server claims.
 */

public final class GameActionService {
    public static final String ACCEPTED = "OK";

    private static final String DUPLICATE = "DUPLICATE";
    private static final String REGION_PREFIX = "REGION_";

    private final AuthorityService authority;
    private final ServerRoleService roles;

    /**
     * @param authority Knows the roles that last.
     * @param roles Changes them.
     */

    public GameActionService(AuthorityService authority, ServerRoleService roles) {
        this.authority = authority;
        this.roles = roles;
    }

    /**
     * Decides one action. A server repeats it until it hears the outcome, which never changes.
     * @param pool The pool.
     * @param submission The action and the server it came from.
     * @param now The current time in milliseconds.
     * @return OK, DUPLICATE, or why it was refused.
     */

    public String accept(Sql pool, ActionSubmission submission, long now) {
        String scope = submission.scope();
        GameAction action = submission.action();
        String id = scope + "/" + action.id();
        return pool.compute(sql -> {
            new StaffDao(sql).lock();
            GameActionDao actions = new GameActionDao(sql);
            String known = actions.findResult(id);
            if (known != null) return known;

            String result = decide(sql, scope, action, now);
            actions.insert(id, now, result);
            audit(sql, scope, action, result);
            return result;
        });
    }

    /**
     * Forgets old outcomes, and the evidence of old reports. The audit keeps the decisions.
     * @param pool The pool.
     * @param now The current time in milliseconds.
     */

    public void deleteExpired(Sql pool, long now) {
        new ReportDao(pool).deleteBefore(now - ModerationConstants.REPORT_RETENTION);
        new GameActionDao(pool).deleteBefore(now - ModerationConstants.ACTION_RETENTION);
    }

    /**
     * @param sql The transaction, holding the staff lock.
     * @param scope The server's registration.
     * @param action What a player asks for.
     * @param now The current time in milliseconds.
     * @return The outcome, once it is carried out.
     */

    private String decide(Sql sql, String scope, GameAction action, long now) {
        try {
            // The server decided these by itself and only reports them.
            if (action.operation() == GameOperation.LOCAL_AUDIT) return requireRegionAction(action);

            Roles actor = findRank(sql, scope, action.actor(), action.role());
            requirePermission(sql, scope, action, actor);
            return carryOut(sql, scope, action, actor, now);
        } catch (ApiException refused) {
            return refused.code;
        }
    }

    /**
     * @param action Something the server did.
     * @return The outcome, unless its name cannot stand in the audit.
     */

    private static String requireRegionAction(GameAction action) {
        if (!action.subject().matches(ModerationConstants.REGION_ACTION_PATTERN)) throw ApiException.invalid();

        return ACCEPTED;
    }

    /**
     * Checks an action against the roles on record, whatever the server concluded.
     * @param sql The transaction.
     * @param scope The server's registration.
     * @param action What a player asks for.
     * @param actor The player's role there.
     */

    private void requirePermission(Sql sql, String scope, GameAction action, Roles actor) {
        String reason = action.reason();
        boolean tooLong = reason.getBytes(StandardCharsets.UTF_8).length > SanctionConstants.ACTION_REASON_BYTES;
        if (reason.isBlank() || tooLong || reason.chars().anyMatch(Character::isISOControl)) throw ApiException.invalid();

        Roles target = findRank(sql, scope, action.target(), action.targetRole());
        boolean self = action.session() == action.member() || action.actor() != 0 && action.actor() == action.target();
        if (!PlayerKeys.isValid(scope) || !action.decision().equals(ACCEPTED) || !actor.permits(action.operation(), target, self))
            throw ApiException.forbidden();
    }

    /**
     * @param sql The transaction.
     * @param scope The server's registration.
     * @param action A permitted action.
     * @param actor The role of the player who asks.
     * @param now The current time in milliseconds.
     * @return The outcome.
     */

    private String carryOut(Sql sql, String scope, GameAction action, Roles actor, long now) {
        GameOperation operation = action.operation();
        if (operation == GameOperation.REPORT) return report(sql, scope, action, now);

        boolean changesRole = operation == GameOperation.GRANT || operation == GameOperation.REVOKE;
        if (!changesRole) requireRankOverStaff(sql, action, actor);
        // The server removes the player itself once this returns.
        if (operation == GameOperation.KICK) return ACCEPTED;

        // Guests leave no account behind to answer for a sanction.
        if (action.actor() <= 0 || action.duration() < 0) throw ApiException.forbidden();

        boolean tooLong = action.duration() == 0 || action.duration() > SanctionConstants.ACTION_MAX_SECONDS;
        // A crafted request cannot turn a temporary ban into a permanent one.
        if (actor == Roles.MODERATOR && tooLong) throw ApiException.forbidden();

        long expires = action.duration() == 0 ? ModerationConstants.NEVER : now + Duration.ofSeconds(action.duration()).toMillis();
        switch (operation) {
            case GRANT -> roles.assign(sql, scope, action.target(), Roles.ADMIN);
            case REVOKE -> roles.assign(sql, scope, action.target(), Roles.PLAYER);
            case MUTE_CHAT, MUTE_VOICE -> mute(sql, scope, action, now, expires);
            case BAN_DEVICE -> ban(sql, scope, action, BanTarget.DEVICE, now, expires);
            case BAN_KEY -> ban(sql, scope, action, BanTarget.PLAYER_KEY, now, expires);
            case BAN_PREFIX -> {
                requirePrefix(action, actor);
                ban(sql, scope, action, BanTarget.IP_PREFIX, now, expires);
            }
            default -> throw ApiException.invalid();
        }
        return ACCEPTED;
    }

    /**
     * Files a report, unless the same one is already there.
     * @param sql The transaction.
     * @param scope The server's registration.
     * @param action The report.
     * @param now The current time in milliseconds.
     * @return The outcome.
     */

    private static String report(Sql sql, String scope, GameAction action, long now) {
        if (action.evidence().size() > SanctionConstants.MAX_EVIDENCE) throw ApiException.invalid();
        // A changed line no longer matches its digest.
        for (ReportEvidence line : action.evidence()) if (!PlayerKeys.hash(line.record()).equals(line.digest())) throw ApiException.invalid();

        String evidence = JsonUtils.toJson(action.evidence());
        if (evidence.getBytes(StandardCharsets.UTF_8).length > SanctionConstants.EVIDENCE_BYTES) throw ApiException.invalid();

        String fingerprint = PlayerKeys.hash(String.join("/", scope, getHandle(action.actor(), action.session()),
                getHandle(action.target(), action.member()), action.reason(), evidence));
        ReportDao reports = new ReportDao(sql);
        if (reports.hasFingerprint(fingerprint)) return DUPLICATE;

        reports.insert(new ReportRow(UUID.randomUUID().toString(), scope, action.actor(), action.target(), action.session(), action.member(),
                action.room(), action.reason(), now, evidence, fingerprint));
        return ACCEPTED;
    }

    /**
     * Protects operators whose website role gives them none in the game.
     * @param sql The transaction.
     * @param action What a player asks for.
     * @param actor The role of the player who asks.
     */

    private void requireRankOverStaff(Sql sql, GameAction action, Roles actor) {
        Role staffRole = action.target() > 0 ? authority.findStaffRole(sql, action.target()) : null;
        // Viewers have no say in the game, so no protection either.
        if (staffRole == null || !staffRole.allows(Role.Permission.KICK)) return;
        if (Roles.valueOf(staffRole.name()).rank() >= actor.rank()) throw ApiException.forbidden();
    }

    /**
     * @param sql The transaction.
     * @param scope The server's registration.
     * @param action The mute.
     * @param now The current time in milliseconds.
     * @param expires When it ends.
     */

    private static void mute(Sql sql, String scope, GameAction action, long now, long expires) {
        // A guest has no account to remember it by.
        if (action.target() <= 0) throw ApiException.invalid();

        new MuteDao(sql).insert(new MuteRow(UUID.randomUUID().toString(), action.target(), action.operation() == GameOperation.MUTE_CHAT,
                action.operation() == GameOperation.MUTE_VOICE, action.reason(), action.actor(), now, expires, scope));
    }

    /**
     * @param sql The transaction.
     * @param scope The server's registration.
     * @param action The ban.
     * @param target What it recognises the player by.
     * @param now The current time in milliseconds.
     * @param expires When it ends.
     */

    private static void ban(Sql sql, String scope, GameAction action, BanTarget target, long now, long expires) {
        if (target != BanTarget.IP_PREFIX && !PlayerKeys.isValid(action.subject())) throw ApiException.invalid();

        BanDao bans = new BanDao(sql);
        String id = UUID.randomUUID().toString();
        bans.insert(new BanRow(id, target.name(), action.subject(), action.reason(), action.actor(), now, expires, null, scope));
        // A shared network or device does not say whose ban this is.
        if (action.target() > 0) bans.insertOwner(id, action.target());
    }

    /**
     * @param action A ban of a network.
     * @param actor The role of the player who asks.
     */

    private static void requirePrefix(GameAction action, Roles actor) {
        String network = action.subject();
        // Wider networks are for the website, where staff see them.
        if (actor != Roles.OWNER || !network.matches(ModerationConstants.GAME_PREFIX_PATTERN)) throw ApiException.forbidden();

        try {
            if (!IpPrefix.canonical(network).equals(network)) throw ApiException.invalid();
        } catch (IllegalArgumentException malformed) {
            throw ApiException.invalid();
        }
    }

    /**
     * @param sql The transaction.
     * @param scope The server's registration.
     * @param account An account, zero or less for a guest.
     * @param claimed The role the server claims. Only the room's own roles count.
     * @return The role the player really has.
     */

    private Roles findRank(Sql sql, String scope, long account, Roles claimed) {
        return Roles.resolve(authority.findGameRole(sql, scope, account), claimed == Roles.CREATOR, claimed == Roles.HOST);
    }

    /**
     * @param sql The transaction.
     * @param scope The server's registration.
     * @param action What a player asked for.
     * @param result The outcome.
     */

    private static void audit(Sql sql, String scope, GameAction action, String result) {
        String name = action.operation() == GameOperation.LOCAL_AUDIT ? REGION_PREFIX + action.subject() : action.operation().name();
        new AuditDao(sql).insert(new AuditRow(getHandle(action.actor(), action.session()), name, getHandle(action.target(), action.member()),
                scope + "/" + action.room() + " " + action.reason(), result, ""));
    }

    /**
     * @param account An account, zero or less for a guest.
     * @param session The player's connection.
     * @return How reports and the audit name the player.
     */

    private static String getHandle(long account, int session) {
        return account > 0 ? Long.toString(account) : ServerSnapshots.getGuestHandle(session);
    }
}
