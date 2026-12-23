package com.openrac.server.moderation;

import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.GameModeration.Action;
import com.openrac.net.packets.model.GameModeration.Command;
import com.openrac.net.packets.model.GameModeration.Submission;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.Roles;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.LobbyRooms;
import com.openrac.server.hub.HubController;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.moderation.ModerationStore.Audit;
import com.openrac.server.moderation.ModerationStore.Case;
import com.openrac.server.moderation.ModerationStore.Rule;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.AdmissionPolicy;
import com.openrac.server.party.Party;
import com.openrac.server.party.PartyController;

import java.nio.BufferUnderflowException;
import java.util.List;

/** Game admin v1. All mutations and their authorization share the membership lock. */

public final class GameAdmin extends IncomingPacket {
    private static final int PAGE = 16;
    private final boolean report;

    /**
     * Handles one registered game packet.
     * @param report Whether this handler accepts report submissions.
     */

    public GameAdmin(boolean report) {
        super(true, report ? Connection::getReportLimit : Connection::getAdmissionLimit);
        this.report = report;
    }

    private static boolean server(Roles role) {
        return role == Roles.OWNER || role == Roles.ADMIN;
    }

    /** Visibility and authorization use this same projection. */

    static int powers(Session actor, Session target) {
        if (actor == target || ModerationStore.identity(actor).equals(ModerationStore.identity(target))) return 0;
        Roles role = AdminService.role(actor), subject = AdminService.role(target);
        int powers = 1 << ModerationStore.REPORT;
        if (role.rank() <= subject.rank()) return powers;
        if (role == Roles.OWNER && !target.getPlayerKey().isEmpty() && RegionAdmin.policy().role(target.getAccountId()) != Roles.ADMIN)
            powers |= 1 << (subject == Roles.ADMIN ? ModerationStore.REVOKE : ModerationStore.GRANT);
        if (role.rank() <= RegionAdmin.policy().protection(target.getAccountId()).rank()) return powers;
        // Moderators never receive team, rename, network or delegation bits.
        if (role == Roles.MODERATOR) {
            powers |= 1 << ModerationStore.KICK | 1 << ModerationStore.CHAT | 1 << ModerationStore.VOICE;
            if (!target.getPlayerKey().isEmpty()) powers |= 1 << ModerationStore.KEY;
            if (!target.getInstallId().isEmpty() && !protectedSubject(actor, target, ModerationStore.DEVICE)) powers |= 1 << ModerationStore.DEVICE;

            return powers;
        }

        Party room = actor.getParty();
        boolean together = room != null && room == target.getParty();
        boolean creator = together && room.creator() == actor.getId();
        if (together && room.isHost(actor) || creator || server(role)) powers |= 1 << ModerationStore.KICK;
        if (together && room.getState() == MatchState.STAGING && target.adminProtocol()
                && (creator || room.isHost(actor) || server(role))) powers |= 1 << ModerationStore.TEAM;
        if (creator || server(role)) powers |= 1 << ModerationStore.CHAT | 1 << ModerationStore.VOICE;
        if (!server(role)) return powers;
        if (!target.getPlayerKey().isEmpty()) powers |= 1 << ModerationStore.KEY;
        if (!target.getPlayerKey().isEmpty() || !target.getInstallId().isEmpty()) powers |= 1 << ModerationStore.RENAME;
        if (!target.getInstallId().isEmpty() && !protectedSubject(actor, target, ModerationStore.DEVICE)) powers |= 1 << ModerationStore.DEVICE;
        if (role == Roles.OWNER) {
            if (!protectedSubject(actor, target, ModerationStore.NETWORK)) powers |= 1 << ModerationStore.NETWORK;
            if (!protectedSubject(actor, target, ModerationStore.IP)) powers |= 1 << ModerationStore.IP;
        }
        return powers;
    }

    /** A shared device or address may also belong to someone the actor cannot sanction. */

    private static boolean protectedSubject(Session actor, Session target, int kind) {
        String subject = ModerationStore.subject(target, kind);
        if (subject.isEmpty() || subject.equals(ModerationStore.subject(actor, kind))) return true;
        return SessionRegistry.members().stream().anyMatch(other -> other != target
                && subject.equals(ModerationStore.subject(other, kind)) && AdminService.protectedRole(other).rank() >= AdminService.role(actor).rank());
    }

    static void roster(Session viewer, List<Session> members) {
        if (members.size() > 64) return;
        PartyPacket out = new PartyPacket(Opcodes.Party.ROLES);
        out.writeUnsignedByte(members.size());
        for (Session member : members) {
            out.writeInt(member.getId());
            out.writeShort((short)powers(viewer, member));
            out.writeString(member.getContactKey());
            out.writeUnsignedByte(AdminService.role(member).wire(viewer.extensions()));
        }
        out.writeString(Subscriptions.recipient());
        Party room = viewer.getParty();
        out.writeUnsignedByte(room != null && room.creator() == viewer.getId() ? 1 : 0);
        viewer.send(out);
    }

    private static List<Session> members(Session actor) {
        return actor.getParty() == null ? LobbyRooms.members(actor) : actor.getParty().getMembers();
    }

    static Session target(Session actor, int id) {
        return members(actor).stream().filter(s -> s.getId() == id).findFirst().orElse(null);
    }

    static void require(boolean valid) {
        if (!valid) throw new BufferUnderflowException();
    }

    static String text(InputBuffer in, int max, boolean empty) {
        String value = in.readStrictString(max);
        require((empty || !value.isBlank()) && value.codePoints().noneMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029));
        return value;
    }

    private static int duration(InputBuffer in) {
        int minutes = in.readInt();
        require(minutes == 0 || minutes == 10 || minutes == 60 || minutes == 1440 || minutes == 10080 || minutes == 43200);
        return minutes;
    }

    private static OutgoingPacket reply(Command op) {
        return new OutgoingPacket(Packets.GAME_ADMIN.ordinal(), op.ordinal());
    }

    /**
     * Rechecks the issuing session under the membership lock.
     * @param connection Active player link.
     * @param in Body after the packet id.
     */

    @Override
    public void handle(Connection connection, InputBuffer in) {
        Session actor = connection.getSession();
        if (!actor.isOn(connection.getChannel())) return;
        require(actor.adminProtocol() && actor.canChat() && AdmissionPolicy.secure(actor));
        synchronized (PartyController.class) {
            int type = report ? in.readUnsignedByte() : Submission.MANUAL.ordinal();
            if (type == Submission.SAMPLE.ordinal()) {
                actor.reports.seal(actor, in);
                return;
            }
            if (type == Submission.RELAY.ordinal()) {
                if (connection.getAdmissionLimit().take()) Reports.relayFlag(actor, in);
                return;
            }
            require(type == Submission.MANUAL.ordinal());
            if (report && !connection.getAdmissionLimit().take()) return;
            boolean[] queued = {false};
            boolean success = AdmissionPolicy.admitted(actor) && !actor.isAway() && !members(actor).isEmpty()
                    && (report ? actor.reports.submit(actor, in) : command(actor, in, queued));
            // Managed commands reply only after commit.
            if (!queued[0]) receipt(actor, success);
        }
    }

    static void receipt(Session actor, boolean success) {
        OutgoingPacket receipt = reply(Command.PLAYER);
        receipt.writeUnsignedByte(success ? 1 : 0);
        actor.send(receipt);
    }

    static boolean command(Session actor, InputBuffer in) {
        return command(actor, in, new boolean[1]);
    }

    private static boolean command(Session actor, InputBuffer in, boolean[] queued) {
        int value = in.readUnsignedByte();
        require(value < Command.VOICE_MUTE.ordinal());
        Command op = Command.values()[value];
        if (op == Command.PLAYER) {
            int kind = in.readUnsignedByte();
            Session target = target(actor, in.readInt());
            int minutes = duration(in);
            int team = kind == ModerationStore.TEAM ? in.readUnsignedByte() : 0;
            String reason = text(in, 128, false);
            require(in.size() == 0 && kind <= ModerationStore.IP && kind != ModerationStore.REPORT && team <= 1);
            if (target == null || (powers(actor, target) & (1 << kind)) == 0) return false;

            Roles grant = RegionAdmin.policy().role(actor.getAccountId());
            // The hub owns durable restrictions on official servers.
            if (HubController.requiresAudit() && grant.rank() >= Roles.MODERATOR.rank() && kind <= ModerationStore.NETWORK
                    && (target.getAccountId() > 0 || kind != ModerationStore.CHAT && kind != ModerationStore.VOICE)) {
                if (!durationAllowed(grant, kind, minutes)) return false;

                queued[0] = AdminService.managed(actor, target, kind, minutes, reason);
                return queued[0];
            }

            boolean accepted = act(actor, target, kind, minutes, team, reason);
            if (accepted) AdminService.audit(actor, target, Action.values()[kind].name(), reason);

            return accepted;
        }
        Roles role = AdminService.role(actor);
        // Moderators can inspect reports but cannot decide their own cases.
        if (!server(role) && !(role == Roles.MODERATOR && (op == Command.REPORTS || op == Command.DETAIL))) return false;
        if (op == Command.REPORTS || op == Command.GAMES || op == Command.BANS) {
            int page = in.readUnsignedShort();
            require(in.size() == 0);
            return listing(actor, op, page);
        }
        if (op == Command.REVIEW) {
            int id = in.readInt(), accept = in.readUnsignedByte();
            require(in.size() == 0 && accept <= 1);
            Audit audit = ModerationStore.entry(actor, "REVIEW", Integer.toString(id), 0, accept == 1 ? "Accepted" : "Dismissed");
            boolean accepted = ModerationStore.local.review(actor, audit, id, accept == 1);
            // The embedded review queue already audits this decision.
            if (accepted && com.openrac.server.Constants.MODE != com.openrac.server.hub.Mode.ALL)
                AdminService.audit(actor, null, "REVIEW", id + " " + audit.reason());

            return accepted;
        }
        if (op == Command.CLOSE) {
            String code = text(in, 6, false), reason = text(in, 128, false);
            require(in.size() == 0 && code.matches("[A-Z0-9]{6}"));
            Party party = PartyController.parties().stream().filter(p -> p.getCode().equals(code)).findFirst().orElse(null);
            if (party == null || !canClose(actor, party) || !ModerationStore.local.log(ModerationStore.entry(actor, "CLOSE", code, 0, reason))) return false;
            for (Session member : party.getMembers()) Sanctions.notice(member, Action.CLOSE.ordinal(), actor.getName(), reason, 0, true);
            boolean closed = "OK".equals(PartyController.moderate(new Admin.Command(0, Admin.Action.CLOSE, 0, code, 0, "", null, null)));
            if (closed) AdminService.audit(actor, null, "CLOSE", code + " " + reason);

            return closed;
        }
        if (op == Command.BROADCAST) {
            String message = text(in, 256, false);
            require(in.size() == 0 && !message.startsWith("{RATCHET3_LOBBY_SETTINGS}"));
            if (!ModerationStore.local.log(ModerationStore.entry(actor, "BROADCAST", "all", 0, message))) return false;
            AdminService.audit(actor, null, "BROADCAST", "Server announcement");
            for (Session member : SessionRegistry.members())
                member.send(new com.openrac.net.packets.out.UiPacket(Opcodes.Ui.NOTICE, message));
            return true;
        }
        if (op == Command.EDIT || op == Command.LIFT) {
            int id = in.readInt(), minutes = duration(in);
            String reason = text(in, 128, false);
            require(in.size() == 0);
            Rule rule = ModerationStore.local.rules().stream().filter(r -> r.id() == id).findFirst().orElse(null);
            if (rule == null || !canEdit(actor, rule)) return false;
            Audit audit = ModerationStore.entry(actor, op.name(), Integer.toString(id), minutes, reason);
            if (!ModerationStore.local.edit(audit, id, op == Command.LIFT)) return false;

            AdminService.audit(actor, null, op.name(), id + " " + reason);
            refresh();
            return true;
        }
        if (op == Command.DETAIL) {
            int id = in.readInt();
            require(in.size() == 0);
            return Reports.detail(actor, id);
        }
        throw new BufferUnderflowException();
    }

    private static boolean canClose(Session actor, Party room) {
        return room.getHost() == actor || AdminService.role(actor).rank() > AdminService.protectedRole(room.getHost()).rank();
    }

    private static boolean canEdit(Session actor, Rule rule) {
        Roles role = AdminService.role(actor);
        if (rule.subject().equals(ModerationStore.subject(actor, rule.kind()))) return false;
        if (SessionRegistry.members().stream().anyMatch(member -> rule.subject().equals(ModerationStore.subject(member, rule.kind()))
                && AdminService.protectedRole(member).rank() >= role.rank())) return false;
        return !ModerationStore.identity(actor).equals(rule.subject()) && (role == Roles.OWNER
                || rule.kind() != ModerationStore.NETWORK && rule.kind() != ModerationStore.IP && ModerationStore.local.role(rule.key(), Roles.PLAYER) != Roles.ADMIN
                && ModerationStore.local.role(rule.key(), Roles.PLAYER) != Roles.OWNER);
    }

    /** Zero means permanent, including for a forged client request. */

    static boolean durationAllowed(Roles role, int kind, int minutes) {
        return role != Roles.MODERATOR || kind == ModerationStore.KICK
                || minutes > 0 && minutes <= com.openrac.net.NetworkConstants.ACTION_MAX_SECONDS / 60;
    }

    static void kick(Session actor, Session target, String reason) {
        Sanctions.kicked(target, actor.getName(), reason);
        PartyController.leave(target);
        target.close();
    }

    private static boolean act(Session actor, Session target, int kind, int minutes, int team, String reason) {
        Party room = actor.getParty();
        // Room creation never turns a game mute into a server sanction.
        boolean creatorMute = room != null && room.creator() == actor.getId()
                && (kind == ModerationStore.CHAT || kind == ModerationStore.VOICE);
        Roles role = AdminService.role(actor);
        if (!durationAllowed(role, kind, minutes)) return false;

        boolean roomOnly = creatorMute || role.rank() < Roles.MODERATOR.rank();
        String op = switch (Action.values()[kind]) {
            case RENAME -> "RENAME";
            case TEAM -> "TEAM_" + team;
            case IP -> "BAN_IP";
            default -> Admin.Operation.values()[kind].name();
        };
        Audit audit = ModerationStore.entry(actor, roomOnly ? room.getCode() + "/" + op : op, ModerationStore.identity(target), roomOnly ? 0 : minutes, reason);
        if (kind == ModerationStore.TEAM) {
            if (!ModerationStore.local.log(audit)) return false;
            OutgoingPacket out = reply(Command.TEAM);
            out.writeString(room.getCode());
            out.writeUnsignedByte(team);
            target.send(out);
            Sanctions.notice(target, kind, actor.getName(), reason, 0, true);
            return true;
        }
        if (roomOnly) {
            if (!ModerationStore.local.log(audit)) return false;
            Sanctions.notice(target, kind, actor.getName(), reason, Long.MAX_VALUE, true);
            if (kind == ModerationStore.KICK) PartyController.eject(target, room.kickReason(actor, target));
            else room.mute(target, kind == ModerationStore.VOICE);
            return true;
        }
        if (kind == ModerationStore.GRANT || kind == ModerationStore.REVOKE) {
            if (!ModerationStore.local.grant(audit, target.getPlayerKey(), kind == ModerationStore.GRANT)) return false;
            AdminService.roster(members(actor));
            return true;
        }
        if (kind == ModerationStore.KICK) {
            if (!ModerationStore.local.log(audit)) return false;
            kick(actor, target, reason);
            return true;
        }
        if (!ModerationStore.local.add(audit, kind, target)) return false;
        refresh();
        return true;
    }

    /**
     * Applies changed local policy to connected and resumable players.
     */

    public static void refresh() {
        synchronized (PartyController.class) {
            for (Session member : SessionRegistry.members()) {
                if (member.refreshLimits()) continue;
                PartyController.leave(member);
                member.close();
            }
        }
    }

    /** A full page fits in a single control frame even with maximum-length text. */

    private static boolean listing(Session actor, Command op, int page) {
        List<Case> reports = op == Command.REPORTS ? ModerationStore.local.pending() : List.of();
        List<Party> rooms = op == Command.GAMES ? PartyController.parties() : List.of();
        List<Rule> rules = op == Command.BANS ? ModerationStore.local.rules() : List.of();
        int size = reports.size() + rooms.size() + rules.size();
        int start = page * PAGE;
        if (start > size) return false;
        int end = Math.min(start + PAGE, size);
        OutgoingPacket out = reply(op);
        out.writeShort((short)page);
        out.writeUnsignedByte(end < size ? 1 : 0);
        out.writeUnsignedByte(end - start);
        for (int i = start; i < end; i++) {
            if (op == Command.REPORTS) {
                Case c = reports.get(i);
                out.writeInt(c.id());
                out.writeString(c.reporter());
                out.writeString(c.player());
                out.writeUnsignedByte(c.reason());
                out.writeString(c.note());
                out.writeUnsignedByte((int)Math.round(100 * ModerationStore.local.score(c.from()).trust().accuracy()));
                out.writeUnsignedByte(Reports.gameChat(c).size());
                out.writeUnsignedByte(c.states().isEmpty() ? 0 : 1);
            } else if (op == Command.GAMES) {
                Party p = rooms.get(i);
                out.writeString(p.getCode());
                out.writeString(p.getHost().getName());
                out.writeString(Sanctions.clipped(p.snapshot().description(), 64));
                out.writeUnsignedByte(p.getPlayers());
                out.writeUnsignedByte(p.getSize());
                out.writeUnsignedByte(canClose(actor, p) ? 1 : 0);
            } else {
                Rule r = rules.get(i);
                out.writeInt(r.id());
                out.writeUnsignedByte(r.kind());
                out.writeString(r.player());
                out.writeString(r.author());
                out.writeString(r.reason());
                out.writeInt(r.until() == ModerationStore.FOREVER ? -1 : (int)Math.max(0, (r.until() - System.currentTimeMillis() + 999) / 1000));
                out.writeUnsignedByte(canEdit(actor, r) ? 1 : 0);
            }
        }
        actor.send(out);
        return true;
    }
}
