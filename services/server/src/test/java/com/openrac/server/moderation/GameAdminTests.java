package com.openrac.server.moderation;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.moderation.banlist.BanList;
import com.openrac.identity.ServerKey;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.model.Roles;
import com.openrac.server.Session;
import com.openrac.server.party.PartyController;

import java.net.InetSocketAddress;
import java.nio.BufferUnderflowException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** In-memory players and isolated policy files exercise both sides of a moderation decision. */

@DisplayName("Game moderation")
class GameAdminTests {
    private static final String owner = "c".repeat(64);
    private static final String key = "a".repeat(64);
    private static final String device = "b".repeat(64);

    private Session user(String name, String root) {
        Session session = new Session(new EmbeddedChannel(), name, false, false, true);
        session.setExtensions(NetworkConstants.EXT_FILTERS | NetworkConstants.EXT_ADMIN);
        session.enableChat(false);
        session.identify(name, root, device, 0);
        return session;
    }

    private InputBuffer action(int kind, Session target, int minutes) {
        OutputBuffer bytes = new OutputBuffer();
        bytes.writeUnsignedByte(0);
        bytes.writeUnsignedByte(kind);
        bytes.writeInt(target.getId());
        bytes.writeInt(minutes);
        bytes.writeString("Spam");
        return new InputBuffer(bytes.toByteArray());
    }

    @Test
    @DisplayName("Host outliers leave a pending review on the key without applying a sanction")
    void testHostReview(@TempDir Path directory) {
        Session host = user("Host", key);
        try {
            PartyController.create(host, "", "rac3-60-1", 1, 4);
            ModerationStore store = new ModerationStore(directory, owner, "");
            store.flagHost(host);
            store.flagHost(host);
            ModerationStore saved = new ModerationStore(directory, owner, "");
            Assertions.assertEquals(1, saved.pending().size());
            ModerationStore.Case flag = saved.pending().getFirst();
            Assertions.assertEquals("k:" + key, flag.to());
            Assertions.assertEquals("Server", flag.reporter());
            Assertions.assertEquals(host.getId(), flag.source().subject());
            Assertions.assertTrue(saved.matching(0, key, device, "Host", null, host.getId()).isEmpty());
        } finally {
            PartyController.leave(host);
        }
    }

    @Test
    @DisplayName("Only opted in clients receive the effective voice deadline and early lift")
    void testVoiceDeadlines() {
        Session target = user("Guest", key);
        EmbeddedChannel channel = (EmbeddedChannel)target.getChannel();
        target.setVoiceMuted(true);
        Assertions.assertNull(channel.readOutbound());
        target.setExtensions(NetworkConstants.EXT_ADMIN | NetworkConstants.EXT_VOICE_MUTE);
        target.greet();
        OutgoingPacket hello = channel.readOutbound();
        Assertions.assertEquals(Packets.HELLO.ordinal(), hello.toByteArray()[0]);
        OutgoingPacket muted = channel.readOutbound();
        Assertions.assertArrayEquals(new byte[]{28, 11, -1, -1, -1, -1}, muted.toByteArray());
        target.setVoiceMuted(false);
        OutgoingPacket lifted = channel.readOutbound();
        Assertions.assertArrayEquals(new byte[]{28, 11, 0, 0, 0, 0}, lifted.toByteArray());
        channel.finishAndReleaseAll();
    }

    @Test
    @DisplayName("Game only mutes and hierarchy")
    void testGameOnlyMutesAndHierarchy() {
        Session creator = user("Host", owner), target = user("Guest", key);
        try {
            PartyController.create(creator, "", "rac3-60-1", 1, 4);
            PartyController.join(target, creator.getParty().getCode(), "rac3-60-1", 1);
            OutputBuffer dropped = new OutputBuffer();
            dropped.writeInt(target.getId());
            dropped.writeUnsignedByte(7);
            Assertions.assertTrue(Reports.relayFlag(creator, new InputBuffer(dropped.toByteArray())));
            Assertions.assertFalse(Reports.relayFlag(target, new InputBuffer(dropped.toByteArray())));
            Assertions.assertThrows(BufferUnderflowException.class, () -> Reports.relayFlag(creator, new InputBuffer(new byte[4])));
            Assertions.assertSame(creator.getParty(), target.getParty());
            Assertions.assertEquals(Roles.CREATOR, AdminService.role(creator));
            Assertions.assertEquals(64, GameAdmin.powers(target, creator));
            Assertions.assertFalse(GameAdmin.command(creator, action(3, target, 60)));
            Assertions.assertFalse(GameAdmin.command(target, action(1, creator, 60)));
            Assertions.assertThrows(BufferUnderflowException.class, () -> GameAdmin.command(creator, action(1, target, 7)));
            Assertions.assertTrue(GameAdmin.command(creator, action(1, target, 60)));
            Assertions.assertTrue(target.chatMuted());
            Assertions.assertFalse(target.voiceMuted());
            Assertions.assertTrue(GameAdmin.command(creator, action(2, target, 0)));
            Assertions.assertTrue(target.voiceMuted());
            PartyController.leave(target);
            Assertions.assertFalse(target.chatMuted());
            Assertions.assertFalse(target.voiceMuted());
            PartyController.join(target, creator.getParty().getCode(), "rac3-60-1", 1);
            Assertions.assertTrue(target.chatMuted());
            Assertions.assertTrue(target.voiceMuted());
            PartyController.leave(target);
            PartyController.leave(creator);
            PartyController.create(target, "", "rac3-60-1", 1, 4);
            Assertions.assertFalse(target.chatMuted());
            Assertions.assertFalse(target.voiceMuted());
        } finally {
            PartyController.leave(target);
            PartyController.leave(creator);
        }
    }

    @Test
    @DisplayName("Policy restart roles edits and audit")
    void testPolicyRestartRolesEditsAndAudit(@TempDir Path folder) throws Exception {
        ModerationStore store = new ModerationStore(folder, owner, "https://host.test/appeal");
        Assertions.assertEquals(Roles.OWNER, store.role(owner, Roles.PLAYER));
        Session actor = user("Head", owner), target = user("Player", key);
        ModerationStore.Audit audit = ModerationStore.entry(actor, "ADD", key, 43200, "Spam");
        Assertions.assertTrue(store.grant(audit, key, true));
        Assertions.assertFalse(store.grant(audit, owner, false));
        Assertions.assertEquals(Roles.ADMIN, store.role(key, Roles.PLAYER));
        Assertions.assertTrue(store.grant(audit, key, false));
        Assertions.assertTrue(store.add(audit, ModerationStore.KEY, target));
        ModerationStore saved = new ModerationStore(folder, owner, "");
        Assertions.assertEquals(Roles.PLAYER, saved.role(key, Roles.PLAYER));
        ModerationStore.Rule rule = saved.matching(0, key, "", "New name", null, 0).getFirst();
        Assertions.assertEquals("Head", rule.author());
        Assertions.assertEquals("Spam", rule.reason());
        Assertions.assertTrue(rule.until() > System.currentTimeMillis() + 29L * 86400000);
        Assertions.assertEquals("https://host.test/appeal", rule.appeal());
        Assertions.assertTrue(saved.edit(ModerationStore.entry(actor, "EDIT", key, 0, "Abuse"), rule.id(), false));
        Assertions.assertEquals(Long.MAX_VALUE, saved.rules().getFirst().until());
        Assertions.assertTrue(saved.edit(audit, rule.id(), true));
        Assertions.assertTrue(saved.rules().isEmpty());
        Assertions.assertTrue(saved.add(audit, ModerationStore.RENAME, target));
        Assertions.assertTrue(saved.matching(0, key, "", "New name", null, 0).isEmpty());
        Assertions.assertFalse(saved.matching(0, key, "", "Player", null, 0).isEmpty());
        Assertions.assertEquals(6, Files.readAllLines(folder.resolve("actions.jsonl")).size());
        Assertions.assertTrue(Sanctions.url("https://trusted.test@elsewhere.test").isEmpty());
        Assertions.assertTrue(Sanctions.url("http://host.test").isEmpty());
    }

    @Test
    @DisplayName("Private address and subnet")
    void testPrivateAddressAndSubnet() {
        InetSocketAddress first = new InetSocketAddress("192.0.2.1", 1);
        InetSocketAddress other = new InetSocketAddress("192.0.2.222", 2);
        Assertions.assertNotEquals(ModerationStore.address(first, true), ModerationStore.address(other, true));
        Assertions.assertEquals(ModerationStore.address(first, false), ModerationStore.address(other, false));
        Assertions.assertEquals(ModerationStore.address(new InetSocketAddress("2001:db8::1", 1), false),
                ModerationStore.address(new InetSocketAddress("2001:db8::ffff", 1), false));
        Assertions.assertTrue(ModerationStore.address(new InetSocketAddress("2001:db8::1", 1), true).isEmpty());
    }

    @Test
    @DisplayName("State evidence")
    void testStateEvidence(@TempDir Path folder) {
        ModerationStore store = new ModerationStore(folder, owner, "");
        Session host = user("Host", owner), player = user("Other", key);
        try {
            PartyController.create(host, "", "rac3-60-1", 1, 8);
            com.openrac.server.party.Party room = host.getParty();
            PartyController.join(player, room.getCode(), "rac3-60-1", 1);
            java.nio.ByteBuffer settings = java.nio.ByteBuffer.allocate(441);
            settings.put((byte)2).putInt(1).putInt(1).putInt(-1).putInt(0);
            settings.order(java.nio.ByteOrder.LITTLE_ENDIAN).putShort(397, (short)41);
            for (int i = 0; i < 8; i++) settings.putShort(241 + i * 2, (short)(i < 2 ? i : -1));
            byte[] data = settings.array();
            Assertions.assertTrue(room.relay(host, 0, new com.openrac.server.relay.RelayFrame(host, data), data));
            PartyController.state(host, com.openrac.net.packets.MatchState.STARTED, false);
            int gen = room.generation();
            Assertions.assertNotEquals(0, gen);
            player.reports.movement(gen, data, com.openrac.utils.Clock.now());

            // Altered health cannot match the first observation.
            byte[] sample = new byte[20];
            sample[13] = 16;
            OutputBuffer seal = new OutputBuffer();
            seal.writeInt(gen);
            seal.writeInt(player.getId());
            seal.writeUnsignedByte(1);
            seal.writeBytes(sample);
            host.reports.seal(host, new InputBuffer(seal.toByteArray()));
            OutputBuffer report = new OutputBuffer();
            report.writeInt(player.getId());
            report.writeUnsignedByte(0);
            report.writeUnsignedByte(0);
            report.writeString("Watch health");
            report.writeUnsignedByte(0);
            report.writeInt(gen);
            report.writeUnsignedByte(1);
            report.writeUnsignedByte(2);
            byte[] altered = sample.clone();
            altered[0] = 4;
            altered[8] = 10;
            report.writeBytes(altered);
            report.writeBytes(sample);
            Assertions.assertTrue(host.reports.submit(host, new InputBuffer(report.toByteArray()), store));
            Assertions.assertFalse(host.reports.submit(host, new InputBuffer(report.toByteArray()), store));
            Assertions.assertArrayEquals(sample, java.util.Base64.getDecoder().decode(store.pending().getFirst().states()));
            Assertions.assertEquals(1, store.pending().getFirst().traffic().size());
            InputBuffer proof = new InputBuffer(Reports.detailPacket(store.pending().getFirst()).toByteArray());
            Assertions.assertEquals(Packets.GAME_ADMIN.ordinal(), proof.readUnsignedByte());
            Assertions.assertEquals(10, proof.readUnsignedByte());
            Assertions.assertEquals(store.pending().getFirst().id(), proof.readInt());
            Assertions.assertEquals(host.getId(), proof.readInt());
            Assertions.assertEquals(player.getId(), proof.readInt());
            Assertions.assertEquals(gen, proof.readInt());
            Assertions.assertEquals(1, proof.readUnsignedByte());
            Assertions.assertEquals(1, proof.readUnsignedByte());
            Assertions.assertTrue(proof.readUnsignedShort() <= 2000);
            Assertions.assertEquals(0, proof.readUnsignedByte());
            Assertions.assertEquals(1, proof.readUnsignedByte());
            Assertions.assertArrayEquals(sample, proof.readRemainingBytes());
            Assertions.assertFalse(player.reports.witnessed(gen, com.openrac.utils.Clock.now() + 120001));
        } finally {
            PartyController.leave(player);
            PartyController.leave(host);
        }
    }

    @Test
    @DisplayName("Refusal before login")
    void testRefusalBeforeLogin() {
        EmbeddedChannel channel = new EmbeddedChannel();
        Assertions.assertTrue(Sanctions.refused(channel, true, 0, "", "", "", true));
        OutgoingPacket response = channel.readOutbound();
        InputBuffer frame = new InputBuffer(response.toByteArray());
        Assertions.assertEquals(29, frame.readUnsignedByte());
        Assertions.assertEquals(ModerationStore.KEY, frame.readUnsignedByte());
        Assertions.assertEquals(2, frame.readUnsignedByte());
        Assertions.assertEquals(-1, frame.readInt());
        Assertions.assertFalse(frame.readString().isBlank());
        Assertions.assertFalse(frame.readString().isBlank());
        Assertions.assertFalse(channel.isOpen());
    }

    @Test
    @DisplayName("Packet bounds")
    void testPacketBounds() {
        Session actor = user("Actor", owner);
        Session target = user("Other", key);
        byte[] bytes = action(1, target, 60).readRemainingBytes();
        for (int i = 0; i < bytes.length; ++i) {
            InputBuffer input = new InputBuffer(Arrays.copyOf(bytes, i));
            Assertions.assertThrows(BufferUnderflowException.class, () -> GameAdmin.command(actor, input));
        }
        for (int i = 0; i < 256; ++i) {
            bytes[1] = (byte)i;
            InputBuffer input = new InputBuffer(Arrays.copyOf(bytes, bytes.length + 1));
            Assertions.assertThrows(BufferUnderflowException.class, () -> GameAdmin.command(actor, input));
        }
    }

    @Test
    @DisplayName("Modern evidence and tampering")
    void testModernEvidenceAndTampering() {
        Session recipient = user("Listener", key);
        OutputBuffer sent = new OutputBuffer();
        sent.writeUnsignedByte(20);
        for (int i = 0; i < 20; ++i) {
            byte[] data = new byte[139];
            data[0] = 17;
            data[4] = (byte)(i + 1);
            Admin.Evidence line = Reports.record(data, 50);
            Reports.forward(recipient, i + 1, i, line);
            sent.writeLong(line.id());
            sent.writeShort((short)data.length);
            sent.writeBytes(data);
        }
        byte[] bytes = sent.toByteArray();
        Assertions.assertEquals(20, recipient.reports.lines(new InputBuffer(bytes), 100).size());
        for (int i = 0; i < bytes.length; i += 11) {
            byte[] bad = Arrays.copyOf(bytes, i);
            Assertions.assertThrows(BufferUnderflowException.class, () -> recipient.reports.lines(new InputBuffer(bad), 100));
        }
        bytes[20] ^= 1;
        Assertions.assertEquals(19, recipient.reports.lines(new InputBuffer(bytes), 100).size());
        Assertions.assertTrue(new Reports().lines(new InputBuffer(bytes), 100).isEmpty());
        Assertions.assertTrue(recipient.reports.lines(new InputBuffer(bytes), com.openrac.utils.Clock.now() + 120000).isEmpty());
    }

    @Test
    @DisplayName("Quick Match uses the first day and reviewed low trust independently")
    void quickMatch(@TempDir Path folder) {
        ModerationStore store = new ModerationStore(folder, owner, "");
        Session player = user("Player", key);
        long now = System.currentTimeMillis() / 1000;
        store.registered(key, now);
        Assertions.assertTrue(store.prefersSimilar(player, now + 86399));
        Assertions.assertFalse(store.prefersSimilar(player, now + 86400));
        store.completed(Set.of(), Set.of("k:" + key));
        Assertions.assertTrue(store.prefersSimilar(player, now + 86400));
    }

    @Test
    @DisplayName("Staff see key age and unreviewed flags across restarts")
    void localRecord(@TempDir Path folder) {
        ModerationStore store = new ModerationStore(folder, owner, "");
        store.registered(key, System.currentTimeMillis() / 1000 - 5 * 86400);
        int before = store.score("k:" + key).trust().score();
        store.flag(key);
        store.flag(key);
        store.flag("");
        store.flushFlags();
        ModerationStore.Record saved = new ModerationStore(folder, owner, "").score("k:" + key);
        Assertions.assertEquals(5, saved.ageDays());
        Assertions.assertEquals(2, saved.flags());
        Assertions.assertEquals(before, saved.trust().score());
    }

    @Test
    @DisplayName("One case per game and reviewed trust")
    void testOneCasePerGameAndReviewedTrust(@TempDir Path folder) {
        ModerationStore store = new ModerationStore(folder, owner, "");
        Assertions.assertTrue(store.quickOnly(key));
        for (int i = 0; i < 3; ++i) store.completed(Set.of("k:" + key), Set.of());
        Assertions.assertFalse(store.quickOnly(key));
        Session actor = user("Head", owner);
        ModerationStore.Audit audit = ModerationStore.entry(actor, "REVIEW", key, 0, "Dismissed");
        int before = store.score("k:" + key).trust().score();
        for (int i = 0; i < 3; ++i) {
            ModerationStore.Case report = new ModerationStore.Case(0, "party" + i, "k:" + key, "k:" + device, "A", "B", 1, "",
                    System.currentTimeMillis(), List.of(), "", new ModerationStore.Source(1, 2, 0, 255), List.of(), false);
            Assertions.assertTrue(store.submit(report));
            Assertions.assertFalse(store.submit(report));
            Assertions.assertTrue(store.review(audit, store.pending().getFirst().id(), false));
        }
        Assertions.assertTrue(store.score("k:" + key).trust().score() < before);
        Assertions.assertTrue(store.rules().isEmpty());
    }

    @Test
    @DisplayName("Subscriptions and rollback")
    void testSubscriptionsAndRollback() throws Exception {
        ServerKey signer = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
        Subscriptions.Source source = new Subscriptions.Source("test", signer.publicKey(), "https://one.test/list", "https://one.test/report");
        BanList list = new BanList("test", 2, 100, 200, List.of(new BanList.Entry(key, BanList.Action.BAN, "Spam", 100, 80, "Appeal", false)));
        Assertions.assertEquals(list, Subscriptions.verify(source, list.sign(signer), null, 110));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Subscriptions.verify(source, list.sign(signer), null, 200));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Subscriptions.verify(source, list.sign(signer),
                new BanList("test", 3, 110, 250, List.of()), 120));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new Subscriptions.Source("test", signer.publicKey(), "http://test", ""));
    }

    @Test
    @DisplayName("Publish and remove")
    void testPublishAndRemove(@TempDir Path directory) throws Exception {
        Path folder = directory.resolve("issuer");
        String pin = Publish.create(folder).publicKey();
        Assertions.assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> Publish.create(folder));
        ServerKey signer = Publish.load(folder);
        Assertions.assertEquals(pin, signer.publicKey());
        BanList list = new BanList("club", 9, 100, 200, List.of(new BanList.Entry(key, BanList.Action.BAN,
                "Spam", 99, 80, "https://club.test/help", false)));
        String document = Publish.release(signer, ModerationStore.json.toJson(list));
        Assertions.assertEquals(list, BanList.verify(document, "club", pin));
        Assertions.assertThrows(IllegalArgumentException.class, () -> BanList.verify(document.replace("Spam", "Hate"), "club", pin));
        Change removal = Change.read(Publish.remove(signer, key, 7, "Offensive name"));
        Assertions.assertEquals("remove", removal.action());
        Assertions.assertEquals(pin, removal.author());
        Assertions.assertEquals(key, removal.root());
        Assertions.assertEquals("Offensive name", removal.text());
        Assertions.assertThrows(IllegalArgumentException.class, () -> Publish.remove(signer, key, 7, " "));
    }

    @Test
    @DisplayName("Sanction frame and numbers")
    void testSanctionFrameAndNumbers() {
        Assertions.assertEquals(28, Packets.GAME_ADMIN.ordinal());
        Assertions.assertEquals(31, Packets.REPORT.ordinal());
        OutgoingPacket packet = Sanctions.packet(2, "Host", "Spam", Long.MAX_VALUE, "https://example.org/help", true, false);
        InputBuffer reader = new InputBuffer(packet.toByteArray());
        Assertions.assertEquals(29, reader.readUnsignedByte());
        Assertions.assertEquals(2, reader.readUnsignedByte());
        Assertions.assertEquals(1, reader.readUnsignedByte());
        Assertions.assertEquals(-1, reader.readInt());
        Assertions.assertEquals("Host", reader.readString());
        Assertions.assertEquals("Spam", reader.readString());
        Assertions.assertEquals("https://example.org/help", reader.readString());
        Assertions.assertEquals(0, reader.size());
    }
}
