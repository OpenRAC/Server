package com.openrac.server.game.moderation;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.SanctionConstants;
import com.openrac.server.controllers.RegionController;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.database.moderation.ModerationRule;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.util.EnumSet;
import java.util.Set;

/**
 * What a player may do to another one, from the ranks both have. Visibility and authorization use
 * this same projection: the menu shows these actions, and every request is checked against them.
 */

public final class AdminPowers {
    private AdminPowers() {}

    /**
     * Lists the actions a player may take against another one.
     * @param actor The acting player.
     * @param target The other player.
     * @return The allowed actions.
     */

    public static Set<Action> find(Session actor, Session target) {
        // Nobody acts against themselves, on a second console either.
        if (actor == target || SubjectKeys.ofPlayer(actor).equals(SubjectKeys.ofPlayer(target))) return EnumSet.noneOf(Action.class);

        Roles role = RoleController.getRole(actor);
        Roles targetRole = RoleController.getRole(target);
        Set<Action> powers = EnumSet.of(Action.REPORT);

        // Anyone may report, only a higher rank acts.
        if (role.rank() <= targetRole.rank()) return powers;

        // The hub's administrators keep their rank whatever the owner says.
        if (role == Roles.OWNER && !target.getPlayerKey().isEmpty() && RegionController.getPolicy().role(target.getAccountId()) != Roles.ADMIN)
            powers.add(targetRole == Roles.ADMIN ? Action.REVOKE : Action.GRANT);

        // The website's staff are protected in the game too.
        if (role.rank() <= RegionController.getPolicy().protection(target.getAccountId()).rank()) return powers;

        // Moderators never receive team, rename, network or delegation bits.
        if (role == Roles.MODERATOR) {
            powers.addAll(Set.of(Action.KICK, Action.CHAT, Action.VOICE));
            addIdentityBans(powers, actor, target);

            return powers;
        }

        addRoomPowers(powers, actor, target, isServerRole(role));

        // The rest outlives the room, which its creator does not decide.
        if (!isServerRole(role)) return powers;

        addIdentityBans(powers, actor, target);

        // A rename needs an identity to hold on to.
        if (!target.getPlayerKey().isEmpty() || !target.getInstallId().isEmpty()) powers.add(Action.RENAME);

        // Whole networks are the owner's decision.
        if (role == Roles.OWNER) {
            addUnlessShared(powers, actor, target, Action.NETWORK);
            addUnlessShared(powers, actor, target, Action.IP);
        }

        return powers;
    }

    /**
     * Adds what the room's host and creator may do in it, and the server's staff in any room.
     * @param powers The actions so far.
     * @param actor The acting player.
     * @param target The other player.
     * @param staff Whether the actor's rank holds on the whole server.
     */

    private static void addRoomPowers(Set<Action> powers, Session actor, Session target, boolean staff) {
        Party room = actor.getParty();
        boolean together = room != null && room == target.getParty();
        boolean creator = together && room.getCreator().is(actor);
        boolean host = together && room.isHost(actor);

        // An elected host may remove players, not mute them.
        if (host || creator || staff) powers.add(Action.KICK);
        // Teams are only open while the room is staging.
        if (together && room.getState() == MatchState.STAGING && target.hasAdminProtocol() && (creator || host || staff)) powers.add(Action.TEAM);
        // The creator's mutes last as long as the game.
        if (creator || staff) powers.addAll(Set.of(Action.CHAT, Action.VOICE));
    }

    /**
     * Adds the bans of a player's key and device.
     * @param powers The actions so far.
     * @param actor The acting player.
     * @param target The other player.
     */

    private static void addIdentityBans(Set<Action> powers, Session actor, Session target) {
        // A guest has no key to ban.
        if (!target.getPlayerKey().isEmpty()) powers.add(Action.KEY);
        // The device id is optional too.
        if (!target.getInstallId().isEmpty()) addUnlessShared(powers, actor, target, Action.DEVICE);
    }

    /**
     * Adds a ban that others may fall under, unless it would hit someone it must not. A shared device
     * or address may also belong to someone the actor cannot sanction.
     * @param powers The actions so far.
     * @param actor The acting player.
     * @param target The other player.
     * @param action DEVICE, NETWORK or IP.
     */

    private static void addUnlessShared(Set<Action> powers, Session actor, Session target, Action action) {
        String subject = SubjectKeys.of(target, action);

        // The actor would ban itself.
        if (subject.isEmpty() || subject.equals(SubjectKeys.of(actor, action))) return;

        int rank = RoleController.getRole(actor).rank();
        boolean covered = SessionController.getSessions().stream().anyMatch(other -> other != target
                && subject.equals(SubjectKeys.of(other, action)) && RoleController.getProtectedRole(other).rank() >= rank);

        // An equal rank on the same line is out of reach.
        if (!covered) powers.add(action);
    }

    /**
     * Turns actions into the bits a roster carries.
     * @param powers The actions.
     * @return A bit per action, at its ordinal.
     */

    public static int toMask(Set<Action> powers) {
        int mask = 0;

        for (Action action : powers) mask |= 1 << action.ordinal();

        return mask;
    }

    /**
     * @param role A rank.
     * @return Whether it holds on the whole server and may change its rules.
     */

    public static boolean isServerRole(Roles role) {
        return role == Roles.OWNER || role == Roles.ADMIN;
    }

    /**
     * Zero means permanent, including for a forged client request.
     * @param role The acting player's rank.
     * @param action What it decides.
     * @param minutes For how long, 0 for good.
     * @return Whether that rank may decide it for so long.
     */

    public static boolean isDurationAllowed(Roles role, Action action, int minutes) {
        // Only moderators have a limit, and a kick has no length.
        if (role != Roles.MODERATOR || action == Action.KICK) return true;

        return minutes > 0 && minutes <= SanctionConstants.ACTION_MAX_SECONDS / 60;
    }

    /**
     * @param actor The acting player.
     * @param room A room.
     * @return Whether the player may close it.
     */

    public static boolean canClose(Session actor, Party room) {
        return room.getHost() == actor || RoleController.getRole(actor).rank() > RoleController.getProtectedRole(room.getHost()).rank();
    }

    /**
     * Tells whether a player may change a sanction. Nobody lifts their own, and an equal rank's stays.
     * @param actor The acting player.
     * @param rule The sanction.
     * @return Whether the player may edit or lift it.
     */

    public static boolean canEdit(Session actor, ModerationRule rule) {
        Roles role = RoleController.getRole(actor);

        // Nobody decides about themselves.
        if (rule.subject().equals(SubjectKeys.of(actor, rule.getAction())) || rule.subject().equals(SubjectKeys.ofPlayer(actor))) return false;

        boolean covered = SessionController.getSessions().stream().anyMatch(member -> rule.subject().equals(SubjectKeys.of(member, rule.getAction()))
                && RoleController.getProtectedRole(member).rank() >= role.rank());

        // It is about somebody of the same rank who is online.
        if (covered) return false;
        // The owner answers to nobody else.
        if (role == Roles.OWNER) return true;

        Roles sanctioned = ServerModeration.local.getRules().getRole(rule.key(), Roles.PLAYER);

        return !rule.isAddress() && sanctioned != Roles.ADMIN && sanctioned != Roles.OWNER;
    }
}
