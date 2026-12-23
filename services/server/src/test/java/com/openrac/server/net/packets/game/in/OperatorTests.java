package com.openrac.server.net.packets.game.in;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.GameModeration.Command;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.policy.ServerSettings;
import com.openrac.common.system.Environment;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.RegionController;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.CommandResult;
import com.openrac.server.game.moderation.Players;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.session.Session;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** A separate test process keeps the operator fixture away from real server policy. */

@DisplayName("Region operator")
class OperatorTests {
    private Session player(String name, String digit) {
        Session session = Players.create(name, digit.repeat(64), digit.repeat(32));

        SessionController.add(session);

        return session;
    }

    private OutputBuffer request(Command command) {
        OutputBuffer body = new OutputBuffer();
        body.writeUnsignedByte(command.ordinal());
        return body;
    }

    private boolean send(Session actor, OutputBuffer body) {
        return IncomingGameAdminPacket.run(actor, new InputBuffer(body.toByteArray())) != CommandResult.REFUSED;
    }

    private boolean action(Session actor, Action action, Session target) {
        OutputBuffer body = request(Command.PLAYER);
        body.writeUnsignedByte(action.ordinal());
        body.writeInt(target.getId());
        body.writeInt(60);
        body.writeString("Test decision");
        return send(actor, body);
    }

    private boolean edit(Session actor, Command command, int id) {
        OutputBuffer body = request(command);
        body.writeInt(id);
        body.writeInt(10);
        body.writeString("Appeal");
        return send(actor, body);
    }

    @Test
    @DisplayName("The configured operator can delegate, protect peers, review, broadcast and close a game")
    void testDelegation(@TempDir Path folder) throws Exception {
        System.setProperty("env.dir", folder.toString());
        Files.writeString(folder.resolve(".env.defaults"), "NAME=Test");
        Environment.load(new String[]{"--admin-actions", "true", "--server-owner-key", "a".repeat(64), "--moderation-dir", folder.toString()});

        Session owner = player("Head", "a");
        Session staff = player("Staff", "b");
        Session guest = player("Player", "c");
        Session peer = player("Other", "d");
        PartyController.create(owner, "Test", "rac3-60-1", 1, 8);
        String code = owner.getParty().getCode();
        MembershipController.join(staff, code, "rac3-60-1", 1);
        MembershipController.join(guest, code, "rac3-60-1", 1);
        MembershipController.join(peer, code, "rac3-60-1", 1);

        Assertions.assertEquals(Roles.OWNER, RoleController.getRole(owner));
        Assertions.assertTrue(action(owner, Action.GRANT, staff));
        Assertions.assertTrue(action(owner, Action.GRANT, peer));
        Assertions.assertEquals(Roles.ADMIN, RoleController.getRole(staff));
        Assertions.assertFalse(action(staff, Action.KEY, owner));
        Assertions.assertFalse(action(staff, Action.KICK, peer));
        Assertions.assertFalse(action(staff, Action.GRANT, guest));
        Assertions.assertTrue(action(owner, Action.REVOKE, peer));

        guest.identify(guest.getName(), guest.getPlayerKey(), guest.getInstallId(), 3);
        ServerPolicy web = new ServerPolicy(ServerSettings.defaults, List.of(), List.of(), Map.of(PlayerKeys.hash("ACCOUNT:3"), Roles.OWNER));
        Assertions.assertEquals("OK", RegionController.apply(new AdminCommand(0, AdminAction.POLICY, 0, "", 0, "", web)));
        Assertions.assertEquals(Roles.PLAYER, RoleController.getRole(guest));
        Assertions.assertFalse(action(staff, Action.VOICE, guest));
        Assertions.assertFalse(action(owner, Action.CHAT, guest));
        Assertions.assertFalse(action(guest, Action.KICK, staff));
        Assertions.assertTrue(AdminPowers.find(staff, guest).contains(Action.REPORT));
        Assertions.assertEquals("OK", RegionController.apply(new AdminCommand(0, AdminAction.POLICY, 0, "", 0, "", ServerPolicy.open)));

        // Even an owner creating a game can mute only there.
        Assertions.assertTrue(action(owner, Action.CHAT, guest));
        Assertions.assertTrue(guest.getAccess().isChatMuted());
        Assertions.assertTrue(ServerModeration.local.getRules().getActive().isEmpty());
        Assertions.assertTrue(action(staff, Action.VOICE, guest));
        Assertions.assertTrue(guest.getAccess().isVoiceMuted());
        int id = ServerModeration.local.getRules().getActive().getFirst().id();
        Assertions.assertTrue(edit(staff, Command.EDIT, id));
        Assertions.assertEquals("Appeal", ServerModeration.local.getRules().getActive().getFirst().reason());
        Assertions.assertTrue(edit(staff, Command.LIFT, id));
        Assertions.assertFalse(guest.getAccess().isVoiceMuted());

        OutputBuffer report = new OutputBuffer();
        report.writeInt(guest.getId());
        report.writeUnsignedByte(3);
        report.writeUnsignedByte(0);
        report.writeString("Spam");
        report.writeUnsignedByte(0);
        report.writeInt(0);
        report.writeUnsignedByte(255);
        report.writeUnsignedByte(0);
        Assertions.assertTrue(new IncomingReportPacket().submit(peer, new InputBuffer(report.toByteArray())));
        for (Command command : new Command[]{Command.REPORTS, Command.GAMES, Command.BANS}) {
            OutputBuffer page = request(command);
            page.writeShort((short)0);
            Assertions.assertFalse(send(guest, page));
            Assertions.assertTrue(send(staff, page));
        }
        OutputBuffer review = request(Command.REVIEW);
        review.writeInt(ServerModeration.local.getPendingReports().getFirst().id());
        review.writeUnsignedByte(1);
        Assertions.assertTrue(send(staff, review));
        Assertions.assertTrue(ServerModeration.local.getPendingReports().isEmpty());
        Assertions.assertTrue(ServerModeration.local.getRules().getActive().isEmpty());

        OutputBuffer alert = request(Command.BROADCAST);
        alert.writeString("Game ending");
        Assertions.assertTrue(send(staff, alert));
        Assertions.assertTrue(action(staff, Action.KICK, guest));
        Assertions.assertFalse(guest.getChannel().isOpen());
        OutputBuffer close = request(Command.CLOSE);
        close.writeString(code);
        close.writeString("Restart");
        Assertions.assertFalse(send(staff, close));
        Assertions.assertTrue(send(owner, close));
        Assertions.assertNull(peer.getParty());
        Assertions.assertTrue(Files.readString(folder.resolve("actions.jsonl")).contains("BROADCAST"));
    }
}
