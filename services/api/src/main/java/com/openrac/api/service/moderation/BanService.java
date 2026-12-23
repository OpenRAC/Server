package com.openrac.api.service.moderation;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.moderation.BanResponse;
import com.openrac.api.model.moderation.BanTarget;
import com.openrac.api.model.request.BanRequest;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.api.utils.AddressUtils;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.moderation.BanDao;
import com.openrac.common.database.moderation.BanRow;
import com.openrac.common.database.players.PlayerDao;
import com.openrac.common.utils.IpPrefix;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Keeps players out, and lets them back in.
 */

public final class BanService {
    private final Storage storage;
    private final AuthorityService authority;

    /**
     * @param storage Keeps the names of banned accounts reserved.
     * @param authority Decides who may ban whom, and where.
     */

    public BanService(Storage storage, AuthorityService authority) {
        this.storage = storage;
        this.authority = authority;
    }

    /**
     * @param sql The request's transaction.
     * @param page Which part of the list.
     * @return Every ban, the latest first, and one more when there are.
     */

    public List<BanResponse> getBans(Sql sql, PageRequest page) {
        return new BanDao(sql).findAll(page.getProbe(), page.offset()).stream().map(BanService::describe).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param request Whom to ban, and for how long.
     * @return The ban. An operator of several servers gets the first of one ban each.
     */

    public BanResponse issue(Sql sql, StaffPrincipal actor, BanRequest request) {
        actor.role().require(request.target().getPermission());
        String subject = resolveSubject(sql, actor, request);
        // Moderators may only keep someone out for a week.
        if (request.isPermanent() || request.seconds() > ModerationConstants.MAX_SHORT_BAN_SECONDS)
            actor.role().require(Role.Permission.BAN_PERMANENT);

        long now = System.currentTimeMillis();
        long expires = request.isPermanent() ? ModerationConstants.NEVER : now + Duration.ofSeconds(request.seconds()).toMillis();
        List<BanRow> bans = authority.getAppointment(sql, actor.id()).getSanctionScopes().stream()
                .map(scope -> new BanRow(UUID.randomUUID().toString(), request.target().name(), subject, request.reason(), actor.id(), now, expires,
                        null, scope)).toList();
        bans.forEach(new BanDao(sql)::insert);
        // A banned name must not become free for someone else.
        if (request.target() == BanTarget.ACCOUNT) storage.retainAccount(sql, RequestBody.parseId(subject));

        return describe(bans.getFirst());
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param id A ban that still stands.
     */

    public void revoke(Sql sql, StaffPrincipal actor, String id) {
        BanDao bans = new BanDao(sql);
        BanRow ban = bans.find(id);
        if (ban == null || ban.revoked() != null) throw ApiException.missing();

        authority.getAppointment(sql, actor.id()).require(ban.scope());
        // Who may not issue a ban may not lift it either.
        if (ban.expires() - ban.issued() > Duration.ofSeconds(ModerationConstants.MAX_SHORT_BAN_SECONDS).toMillis())
            actor.role().require(Role.Permission.BAN_PERMANENT);

        bans.revoke(id, System.currentTimeMillis());
    }

    /**
     * @param ban A ban.
     * @return It as staff see it.
     */

    public static BanResponse describe(BanRow ban) {
        boolean permanent = ban.expires() == ModerationConstants.NEVER;
        return new BanResponse(ban.id(), ban.scope(), ban.target().toLowerCase(Locale.ROOT), ban.subject(), ban.actor(), ban.reason(),
                TimeUtils.toIso(ban.issued()), permanent, permanent ? null : TimeUtils.toIso(ban.expires()),
                ban.revoked() == null ? null : TimeUtils.toIso(ban.revoked()));
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param request Whom to ban.
     * @return The one spelling of what the ban recognises the player by.
     */

    private String resolveSubject(Sql sql, StaffPrincipal actor, BanRequest request) {
        String value = request.value();
        return switch (request.target()) {
            case ACCOUNT -> {
                long account = RequestBody.parseId(value);
                authority.requirePlayer(sql, account);
                authority.requireAuthorityOver(sql, actor, account);
                yield value;
            }
            case PLAYER_KEY -> {
                Long account = new PlayerDao(sql).findIdByKey(value);
                // A key can be banned before anyone registers with it.
                if (account != null) authority.requireAuthorityOver(sql, actor, account);
                yield requireKey(value);
            }
            case DEVICE -> requireKey(value);
            case IP -> AddressUtils.canonicalize(value);
            case IP_PREFIX -> canonicalizePrefix(value);
        };
    }

    /**
     * @param value A public key or a device's digest.
     * @return The same value. Anything else is refused.
     */

    private static String requireKey(String value) {
        if (!PlayerKeys.isValid(value)) throw ApiException.invalid();

        return value;
    }

    /**
     * @param value A network as typed.
     * @return Its one spelling.
     */

    private static String canonicalizePrefix(String value) {
        try {
            return IpPrefix.canonical(value);
        } catch (IllegalArgumentException malformed) {
            throw ApiException.invalid();
        }
    }
}
