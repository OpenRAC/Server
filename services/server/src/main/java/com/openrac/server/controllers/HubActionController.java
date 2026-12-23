package com.openrac.server.controllers;

import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.system.constants.SanctionConstants;
import com.openrac.server.game.moderation.ActionRequest;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.LegacyPowers;
import com.openrac.server.game.party.KickReason;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;
import com.openrac.server.utils.TextUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The decisions waiting for the hub, which saves each one with its audit entry before it takes
 * effect here. Only an authenticated registration can deliver them. Callers hold the membership
 * lock.
 */

public final class HubActionController {
    private static final Map<String, PendingAction> waiting = new LinkedHashMap<>(); // By request id, oldest first.

    private HubActionController() {}

    /**
     * Sends a request to the hub.
     * @param request The request.
     * @param kick Why the host may kick the player, or null for any other request.
     * @param reason The reason to record.
     * @param menu Whether it comes from the game's admin menu.
     * @return Whether it is on its way.
     */

    static boolean submit(ActionRequest request, KickReason kick, String reason, boolean menu) {
        // A stalled hub must not collect requests without end.
        if (waiting.size() >= ModerationConstants.MAX_WAITING_ACTIONS) return false;

        Session actor = request.actor();
        Session target = request.target();
        boolean permitted = request.permitted();

        GameAction action = new GameAction(UUID.randomUUID().toString(), request.operation(), actor.getAccountId(), actor.getId(), RoleController.getRole(actor),
                target == null ? 0 : target.getAccountId(), request.targetId(), target == null ? Roles.PLAYER : RoleController.getRole(target),
                permitted ? LegacyPowers.getSubject(request.operation(), target) : "", getRoomCode(actor), request.seconds(), reason,
                permitted ? request.evidence() : List.of(), permitted ? "OK" : "DENIED");

        send(new PendingAction(action, kick, menu));
        return true;
    }

    /**
     * Records a decision this server made itself, which the hub never carries out again.
     * @param actor The player who decided.
     * @param target The player it is about, or null.
     * @param operation What was done.
     * @param reason Why.
     */

    public static void audit(Session actor, Session target, String operation, String reason) {
        // Only a managed region reports to a hub.
        if (!HubController.requiresAudit() || waiting.size() >= ModerationConstants.MAX_WAITING_AUDITS) return;

        // Code and case prefixes share the reason field's byte budget.
        String shortened = TextUtils.clip(reason, SanctionConstants.ACTION_REASON_BYTES);

        GameAction action = new GameAction(UUID.randomUUID().toString(), GameOperation.LOCAL_AUDIT, actor.getAccountId(), actor.getId(),
                RoleController.getRole(actor), target == null ? 0 : target.getAccountId(), target == null ? actor.getId() : target.getId(), Roles.PLAYER,
                operation, getRoomCode(actor), 0, shortened, List.of(), "OK");

        send(new PendingAction(action, null, false));
    }

    /**
     * Sends the oldest requests again, with their original ids, in case the hub never got them.
     */

    public static void retry() {
        synchronized (PartyController.class) {
            waiting.values().stream().limit(ModerationConstants.RETRIED_ACTIONS).map(PendingAction::action).forEach(HubController::submit);
        }
    }

    /**
     * Applies the hub's answer, if what it was about still holds.
     * @param result The hub's answer, whose room field names the request.
     */

    public static void complete(AdminCommand result) {
        PendingAction pending = waiting.remove(result.room());

        // Answered before, or an audit entry that asks for nothing.
        if (pending == null || pending.action().operation() == GameOperation.LOCAL_AUDIT) return;

        GameAction action = pending.action();
        Session actor = SessionController.get(action.session());

        // The player left, or somebody else took its session over.
        if (actor == null || actor.getAccountId() != action.actor()) return;

        boolean saved = action.decision().equals("OK") && (result.message().equals("OK") || result.message().equals("DUPLICATE"));
        boolean kick = action.operation() == GameOperation.KICK;

        // The two menus read different receipts.
        if (pending.menu()) GameAdminController.sendReceipt(actor, saved && (!kick || completeKick(actor, action)));
        else ModerationController.sendReceipt(actor, action.operation(), saved && (!kick || completeHostKick(actor, pending)));
    }

    /**
     * Kicks a player for the admin menu, if it is still the same one in the same room and the
     * actor's rights still allow it.
     * @param actor The player who decided.
     * @param action The decision.
     * @return Whether the player was kicked.
     */

    private static boolean completeKick(Session actor, GameAction action) {
        Session target = RoleController.findMember(actor, action.member());
        boolean same = target != null && target.getAccountId() == action.target() && getRoomCode(actor).equals(action.room());

        // The player left, or its role changed while the hub decided.
        if (!same || !AdminPowers.find(actor, target).contains(Action.KICK)) return false;

        GameAdminController.kick(actor, target, action.reason());
        return true;
    }

    /**
     * Kicks a player for a host. Looks through the original party only, seats waiting to resume
     * included: a late answer must not follow the player elsewhere or remove who replaced it.
     * @param actor The host.
     * @param pending The decision.
     * @return Whether the player was kicked.
     */

    private static boolean completeHostKick(Session actor, PendingAction pending) {
        GameAction action = pending.action();
        Party party = actor.getParty();

        // The actor moved on while the hub decided.
        if (party == null || !party.getCode().equals(action.room())) return false;

        Session target = party.getMembers().stream()
                .filter(member -> member.getId() == action.member() && member.getAccountId() == action.target())
                .findFirst()
                .orElse(null);

        // The host may have changed while the hub decided.
        if (target == null || !LegacyPowers.isPermitted(actor, target, action.operation())) return false;

        KickReason current = party.getConduct().getKickReason(actor, target);
        boolean conditional = pending.kick() == KickReason.HOST_IDLE || pending.kick() == KickReason.HOST_AWAY;

        // A delayed idle or away decision expires when activity returns.
        if (conditional && pending.kick() != current) return false;

        ModerationController.ejectMember(actor, target, current, action.reason());
        return true;
    }

    /**
     * Remembers a decision until the hub answers, and sends it.
     * @param pending The decision.
     */

    private static void send(PendingAction pending) {
        waiting.put(pending.action().id(), pending);
        HubController.submit(pending.action());
    }

    /**
     * @param actor A player.
     * @return The code of its room, empty outside of one.
     */

    private static String getRoomCode(Session actor) {
        return actor.getParty() == null ? "" : actor.getParty().getCode();
    }

    /**
     * A decision on its way to the hub.
     * @param action What the hub was sent.
     * @param kick Why the host may kick the player, or null. Only what the server saw makes a kick
     *             conditional.
     * @param menu Whether it comes from the game's admin menu.
     */

    private record PendingAction(GameAction action, KickReason kick, boolean menu) {}
}
