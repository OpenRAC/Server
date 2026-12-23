package com.openrac.server.moderation;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.IpPrefix;
import com.openrac.net.packets.model.Roles;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.LobbyRooms;
import com.openrac.server.hub.HubController;
import com.openrac.server.hub.Mode;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.party.AdmissionPolicy;
import com.openrac.server.party.Party;
import com.openrac.server.party.PartyController.KickReason;
import com.openrac.server.party.PartyController;
import com.openrac.utils.logger.Log;

import java.net.InetSocketAddress;
import java.nio.BufferUnderflowException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Only an authenticated registration can deliver decisions to the hub's administrative store. */

public final class AdminService {
    private static final Map<String, Pending> pending = new LinkedHashMap<>();

    /** Only a local observation may make a kick conditional. */

    private record Pending(Admin.GameAction action, KickReason reason, boolean modern) {}

    /**
     * @param session Current player.
     * @return The effective scoped and room role.
     */

    public static Roles role(Session session) {
        Party party = session.getParty();
        return Roles.resolve(ModerationStore.local.role(session.getPlayerKey(), RegionAdmin.policy().role(session.getAccountId())), party != null && party.creator() == session.getId(),
                party != null && party.isHost(session));
    }

    static Roles protectedRole(Session target) {
        Roles game = role(target);
        Roles web = RegionAdmin.policy().protection(target.getAccountId());
        return game.strongest(web);
    }

    private static boolean permitted(Session actor, Session target, Admin.Operation op) {
        boolean same = actor == target || actor.getAccountId() > 0 && actor.getAccountId() == target.getAccountId();
        Roles rank = op == Admin.Operation.GRANT || op == Admin.Operation.REVOKE ? role(target) : protectedRole(target);
        if (!role(actor).permits(op, rank, same)) return false;
        if (op == Admin.Operation.KICK) return actor.getParty() != null && actor.getParty() == target.getParty();
        if (op == Admin.Operation.REPORT) return !ModerationStore.identity(actor).equals(ModerationStore.identity(target));
        if (!HubController.moderates()) return false;
        return switch (op) {
            case BAN_KEY -> !target.getPlayerKey().isEmpty();
            case BAN_DEVICE -> !target.getInstallId().isEmpty();
            case BAN_PREFIX -> role(actor) == Roles.OWNER && target.getChannel().remoteAddress() instanceof InetSocketAddress;
            case GRANT -> target.getAccountId() > 0 && role(target) != Roles.ADMIN;
            case REVOKE -> role(target) == Roles.ADMIN;
            default -> target.getAccountId() > 0;
        };
    }

    /** No private enforcement identifiers in a roster. Rights are hints, rechecked on every request. */

    public static void roster(List<Session> members) {
        roster(members, members);
    }

    private static List<Session> visibleRoles(List<Session> members, Session viewer) {
        if (members.size() <= 32 || viewer.adminProtocol() && viewer.social.rooms(viewer)) return members;
        List<Session> window = members.subList(0, 32);
        if (window.contains(viewer)) return window;
        List<Session> result = new java.util.ArrayList<>(window);
        result.set(31, viewer);
        return result;
    }

    /** Older role readers accept at most thirty-two entries, including their own. */
    public static void roster(List<Session> members, List<Session> viewers) {
        for (Session viewer : viewers) {
            if (!viewer.filters() || viewer.card() == null || viewer.isAway()) continue;
            List<Session> visible = visibleRoles(members, viewer);
            if (viewer.adminProtocol()) {
                GameAdmin.roster(viewer, visible);
                continue;
            }
            PartyPacket packet = new PartyPacket(Opcodes.Party.ROLES);
            packet.writeUnsignedByte(visible.size());
            for (Session member : visible) {
                int actions = 0;
                for (Admin.Operation operation : Admin.Operation.values()) if (permitted(viewer, member, operation)) actions |= 1 << operation.ordinal();
                packet.writeInt(member.getId());
                packet.writeShort((short)actions);
                packet.writeString(member.getContactKey());
            }
            viewer.send(packet);
        }
    }

    private static String subject(Admin.Operation operation, Session target) {
        return switch (operation) {
            case BAN_KEY -> target.getPlayerKey();
            case BAN_DEVICE -> target.getInstallId();
            case BAN_PREFIX -> {
                byte[] address = ((InetSocketAddress)target.getChannel().remoteAddress()).getAddress().getAddress();
                yield IpPrefix.network(address, address.length == 4 ? 24 : 64);
            }
            default -> "";
        };
    }

    /**
     * Validates a moderation request against current membership.
     * @param actor Requesting player.
     * @param in Request payload.
     */

    public static void receive(Session actor, InputBuffer in) {
        int op = in.readUnsignedByte();
        if (!actor.filters() || !AdmissionPolicy.secure(actor) || op >= Admin.Operation.LOCAL_AUDIT.ordinal()) throw new BufferUnderflowException();
        Admin.Operation operation = Admin.Operation.values()[op];
        if (actor.adminProtocol() && operation != Admin.Operation.REPORT) throw new BufferUnderflowException();
        int id = in.readInt();
        int duration = in.readInt();
        String reason = in.readStrictString(NetworkConstants.ACTION_REASON_BYTES);
        if (id < 1 || duration < 1 || duration > NetworkConstants.ACTION_MAX_SECONDS || reason.isBlank() || reason.chars().anyMatch(Character::isISOControl))
            throw new BufferUnderflowException();

        synchronized (PartyController.class) {
            Party party = actor.getParty();
            List<Session> audience = party == null ? LobbyRooms.members(actor) : party.getMembers();
            Session target = audience.stream().filter(member -> member.getId() == id).findFirst().orElse(null);
            List<Admin.Evidence> evidence = operation == Admin.Operation.REPORT ? actor.reports.match(id, in, com.openrac.utils.Clock.now()) : List.of();
            if (evidence != null && in.size() != 0) throw new BufferUnderflowException();
            // A receipt proves delivery even outside the sender's room.
            if (target == null && evidence != null && !evidence.isEmpty()) target = SessionRegistry.get(id);
            boolean ok = target != null && evidence != null && permitted(actor, target, operation);
            // Remote managed regions forward reference reports over their authenticated hub link.
            if (operation == Admin.Operation.REPORT && (Constants.MODE == Mode.ALL
                    || !HubController.requiresAudit() || actor.adminProtocol())) {
                receipt(actor, operation, ok && Reports.references(actor, target, reason, evidence));
            } else if (!submit(actor, target, id, operation, duration, reason, evidence, ok)) receipt(actor, operation, false);
        }
    }

    /** A legacy host kick goes through the same target hierarchy and audit path. */

    public static boolean kick(Session actor, Session target) {
        boolean ok = permitted(actor, target, Admin.Operation.KICK);
        return submit(actor, target, target.getId(), Admin.Operation.KICK, 1, "Host kick", List.of(), ok) && ok;
    }

    private static boolean submit(Session actor, Session target, int id, Admin.Operation op, int seconds, String reason,
                                  List<Admin.Evidence> evidence, boolean ok) {
        return submit(actor, target, id, op, seconds, reason, evidence, ok, false);
    }

    /** Managed menu sanctions wait for the same transaction as legacy actions. */

    static boolean managed(Session actor, Session target, int kind, int minutes, String reason) {
        // A managed region must fail closed while disconnected.
        if (!HubController.moderates()) return false;

        return submit(actor, target, target.getId(), Admin.Operation.values()[kind], minutes * 60, reason, List.of(), true, true);
    }

    /** Record region-only decisions without ever replaying them as hub mutations. */

    static void audit(Session actor, Session target, String operation, String reason) {
        if (!HubController.requiresAudit() || pending.size() >= 512) return;

        // Code and case prefixes share the reason field's byte budget.
        reason = Sanctions.clipped(reason, NetworkConstants.ACTION_REASON_BYTES);
        String id = UUID.randomUUID().toString();
        Admin.GameAction action = new Admin.GameAction(id, Admin.Operation.LOCAL_AUDIT, actor.getAccountId(), actor.getId(), role(actor),
                target == null ? 0 : target.getAccountId(), target == null ? actor.getId() : target.getId(), Roles.PLAYER, operation,
                actor.getParty() == null ? "" : actor.getParty().getCode(), 0, reason, List.of(), "OK");
        pending.put(id, new Pending(action, null, false));
        HubController.submit(action);
    }

    private static boolean submit(Session actor, Session target, int id, Admin.Operation op, int seconds, String reason,
                                  List<Admin.Evidence> evidence, boolean ok, boolean modern) {
        // Never copy the client's reason into operational logs.
        KickReason kick = ok && !modern && op == Admin.Operation.KICK ? actor.getParty().kickReason(actor, target) : null;
        Log.info("Moderation session=" + actor.getId() + " target=" + id + " action=" + op + " allowed=" + ok
                + (kick == null ? "" : " reason=" + kick) + ".");
        // Record the observed state even when the native reason is generic.
        if (kick == KickReason.HOST_IDLE || kick == KickReason.HOST_AWAY) reason = kick.name();

        // Standalone host kicks use the local audit log.
        if (!HubController.moderates()) {
            // A disconnected managed region must not silently become a standalone moderator.
            if (HubController.requiresAudit()) return false;
            if (kick != null) {
                if (!ModerationStore.local.log(ModerationStore.entry(actor, "KICK", ModerationStore.identity(target), 0, reason))) return false;
                Sanctions.notice(target, 0, actor.getName(), reason, Long.MAX_VALUE, true);
                PartyController.eject(target, kick);
            }
            if (op == Admin.Operation.KICK) receipt(actor, op, ok);
            return op == Admin.Operation.KICK;
        }
        if (pending.size() >= 256) return false;
        String request = UUID.randomUUID().toString();
        Admin.GameAction action = new Admin.GameAction(request, op, actor.getAccountId(), actor.getId(), role(actor),
                target == null ? 0 : target.getAccountId(), id, target == null ? Roles.PLAYER : role(target),
                ok ? subject(op, target) : "", actor.getParty() == null ? "" : actor.getParty().getCode(), seconds, reason,
                ok ? evidence : List.of(), ok ? "OK" : "DENIED");
        pending.put(request, new Pending(action, kick, modern));
        HubController.submit(action);
        return true;
    }

    /** Resends outstanding requests with their original audit identifiers. */

    public static void retry() {
        synchronized (PartyController.class) {
            pending.values().stream().limit(16).map(Pending::action).forEach(HubController::submit);
        }
    }

    /**
     * Applies a committed decision to the original membership.
     * @param result Authenticated hub response.
     */

    public static void result(Admin.Command result) {
        Pending request = pending.remove(result.room());
        if (request == null) return;
        Admin.GameAction action = request.action();
        // An audit acknowledgement never authorizes an action.
        if (action.operation() == Admin.Operation.LOCAL_AUDIT) return;

        Session actor = SessionRegistry.get(action.session());
        if (actor == null || actor.getAccountId() != action.actor()) return;
        boolean accepted = action.decision().equals("OK") && (result.message().equals("OK") || result.message().equals("DUPLICATE"));
        if (request.modern) {
            // Recheck the exact member after the authorization round trip.
            if (accepted && action.operation() == Admin.Operation.KICK) {
                Session target = GameAdmin.target(actor, action.member());
                String room = actor.getParty() == null ? "" : actor.getParty().getCode();
                accepted = target != null && target.getAccountId() == action.target() && room.equals(action.room())
                        && (GameAdmin.powers(actor, target) & 1 << ModerationStore.KICK) != 0;
                if (accepted) GameAdmin.kick(actor, target, action.reason());
            }

            GameAdmin.receipt(actor, accepted);
            return;
        }
        if (accepted && action.operation() == Admin.Operation.KICK) {
            /* Search the original party, including seats waiting to resume. A late result
             * must never follow the target into another party or remove a replacement. */
            Party party = actor.getParty();
            Session target = party == null || !party.getCode().equals(action.room()) ? null : party.getMembers().stream()
                    .filter(member -> member.getId() == action.member() && member.getAccountId() == action.target()).findFirst().orElse(null);
            accepted = target != null && permitted(actor, target, action.operation());
            // A delayed idle or away decision expires when activity returns.
            if (accepted) {
                KickReason current = party.kickReason(actor, target);
                boolean conditional = request.reason() == KickReason.HOST_IDLE || request.reason() == KickReason.HOST_AWAY;
                accepted = !conditional || request.reason() == current;
                // Membership and observed state still authorize this removal.
                if (accepted) {
                    Sanctions.notice(target, 0, actor.getName(), action.reason(), Long.MAX_VALUE, true);
                    PartyController.eject(target, current);
                }
            }
        }
        receipt(actor, action.operation(), accepted);
    }

    private static void receipt(Session actor, Admin.Operation operation, boolean accepted) {
        if (!actor.filters()) return;
        PartyPacket packet = new PartyPacket(Opcodes.Party.RECEIPT);
        packet.writeUnsignedByte(operation.ordinal());
        packet.writeUnsignedByte(accepted ? 1 : 0);
        actor.send(packet);
    }
}
