package com.openrac.server.moderation;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.identity.PlayerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.GameModeration.Action;
import com.openrac.net.packets.model.GameModeration.Command;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.model.Roles;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.party.PartyController;
import com.openrac.system.Environment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** A separate test process keeps the operator fixture away from real server policy. */

@DisplayName("Region operator")
class OperatorTests {
    private Session player(String name, String digit) {
        Session session = new Session(new EmbeddedChannel(), name, false, false, true);
        session.setExtensions(NetworkConstants.EXT_FILTERS | NetworkConstants.EXT_ADMIN);
        session.enableChat(false);
        session.identify(name, digit.repeat(64), digit.repeat(32), 0);
        SessionRegistry.add(session);
        return session;
    }

    private OutputBuffer request(Command command) {
        OutputBuffer body = new OutputBuffer();
        body.writeUnsignedByte(command.ordinal());
        return body;
    }

    private boolean send(Session actor, OutputBuffer body) {
        return GameAdmin.command(actor, new InputBuffer(body.toByteArray()));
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
        PartyController.join(staff, code, "rac3-60-1", 1);
        PartyController.join(guest, code, "rac3-60-1", 1);
        PartyController.join(peer, code, "rac3-60-1", 1);

        Assertions.assertEquals(Roles.OWNER, AdminService.role(owner));
        Assertions.assertTrue(action(owner, Action.GRANT, staff));
        Assertions.assertTrue(action(owner, Action.GRANT, peer));
        Assertions.assertEquals(Roles.ADMIN, AdminService.role(staff));
        Assertions.assertFalse(action(staff, Action.KEY, owner));
        Assertions.assertFalse(action(staff, Action.KICK, peer));
        Assertions.assertFalse(action(staff, Action.GRANT, guest));
        Assertions.assertTrue(action(owner, Action.REVOKE, peer));

        guest.setAccountId(3);
        Admin.Policy web = new Admin.Policy(Admin.Settings.defaults, List.of(), List.of(), Map.of(PlayerKeys.hash("ACCOUNT:3"), Roles.OWNER));
        Assertions.assertEquals("OK", RegionAdmin.apply(new Admin.Command(0, Admin.Action.POLICY, 0, "", 0, "", web)));
        Assertions.assertEquals(Roles.PLAYER, AdminService.role(guest));
        Assertions.assertFalse(action(staff, Action.VOICE, guest));
        Assertions.assertFalse(action(owner, Action.CHAT, guest));
        Assertions.assertFalse(action(guest, Action.KICK, staff));
        Assertions.assertTrue((GameAdmin.powers(staff, guest) & 1 << Action.REPORT.ordinal()) != 0);
        Assertions.assertEquals("OK", RegionAdmin.apply(new Admin.Command(0, Admin.Action.POLICY, 0, "", 0, "", Admin.Policy.open)));

        // Even an owner creating a game can mute only there.
        Assertions.assertTrue(action(owner, Action.CHAT, guest));
        Assertions.assertTrue(guest.chatMuted());
        Assertions.assertTrue(ModerationStore.local.rules().isEmpty());
        Assertions.assertTrue(action(staff, Action.VOICE, guest));
        Assertions.assertTrue(guest.voiceMuted());
        int id = ModerationStore.local.rules().getFirst().id();
        Assertions.assertTrue(edit(staff, Command.EDIT, id));
        Assertions.assertEquals("Appeal", ModerationStore.local.rules().getFirst().reason());
        Assertions.assertTrue(edit(staff, Command.LIFT, id));
        Assertions.assertFalse(guest.voiceMuted());

        OutputBuffer report = new OutputBuffer();
        report.writeInt(guest.getId());
        report.writeUnsignedByte(3);
        report.writeUnsignedByte(0);
        report.writeString("Spam");
        report.writeUnsignedByte(0);
        report.writeInt(0);
        report.writeUnsignedByte(255);
        report.writeUnsignedByte(0);
        Assertions.assertTrue(peer.reports.submit(peer, new InputBuffer(report.toByteArray())));
        for (Command command : new Command[]{Command.REPORTS, Command.GAMES, Command.BANS}) {
            OutputBuffer page = request(command);
            page.writeShort((short)0);
            Assertions.assertFalse(send(guest, page));
            Assertions.assertTrue(send(staff, page));
        }
        OutputBuffer review = request(Command.REVIEW);
        review.writeInt(ModerationStore.local.pending().getFirst().id());
        review.writeUnsignedByte(1);
        Assertions.assertTrue(send(staff, review));
        Assertions.assertTrue(ModerationStore.local.pending().isEmpty());
        Assertions.assertTrue(ModerationStore.local.rules().isEmpty());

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
