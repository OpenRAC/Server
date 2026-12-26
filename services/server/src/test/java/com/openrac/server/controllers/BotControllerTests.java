package com.openrac.server.controllers;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.server.SessionTestCase;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.BotConstants;

import io.netty.channel.embedded.EmbeddedChannel;

/**
 * Checks who may bring bots, what a ticket is good for and when a bot has to leave.
 */

@DisplayName("Bot Tests")
class BotControllerTests extends SessionTestCase {
    private static final int GAME = CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_LATE_JOIN | CapabilityConstants.EXT_BOTS;

    private final Session host = openGame();
    private Party party;

    /**
     * Opens a room of three slots.
     */

    @BeforeEach
    void openRoom() throws Exception {
        ServerKeys.install(TestKeys.create());
        PartyController.create(host, "game", FAMILY, 1, 3);
        party = host.getParty();
        clear(host);
    }

    /**
     * Releases the test's server key.
     */

    @AfterEach
    void removeKey() {
        ServerKeys.install(null);
    }

    /**
     * @return A session whose game can run bots.
     */

    private Session openGame() {
        Session session = open();

        session.getClient().setExtensions(GAME);

        return session;
    }

    /**
     * Opens a full room of twenty-four.
     * @return Its host. Sixteen players and seven bots are with it.
     */

    private Session fillRoom() {
        Session owner = openWide();

        PartyController.create(owner, "large", FAMILY, 1, 24);

        for (int i = 0; i < 16; i++) MembershipController.join(openWide(), owner.getParty().getCode(), FAMILY, 1);

        for (int i = 0; i < 7; i++) {
            Session bot = logIn(ask(owner));

            bot.getClient().describe(1, "", DiscRegion.PAL, 24);
            BotController.follow(bot);
            MembershipController.join(bot, owner.getParty().getCode(), FAMILY, 1);
        }

        return owner;
    }

    /**
     * @return A session whose game shows rooms of twenty-four.
     */

    private Session openWide() {
        Session session = openGame();

        session.getClient().describe(1, "", DiscRegion.PAL, 24);

        return session;
    }

    /**
     * @param room A room.
     * @return How many of its members are bots.
     */

    private static long countBots(Party room) {
        return room.getMembers().stream().filter(member -> member.getClient().isBot()).count();
    }

    /**
     * Forgets everything a session was sent.
     * @param session The session.
     */

    private static void clear(Session session) {
        ((EmbeddedChannel) session.getChannel()).releaseOutbound();
    }

    /**
     * Asks for a bot's ticket.
     * @param session The session asking.
     * @return The ticket, empty for none.
     */

    private static String ask(Session session) {
        clear(session);
        send(session, new OutgoingPacket(Packets.INVITE.ordinal(), Opcodes.InviteRequest.BOT_TICKET.ordinal()));
        InputBuffer reply = read(session);
        Assertions.assertEquals(Opcodes.InviteReply.BOT_TICKET.ordinal(), reply.readUnsignedByte());

        return reply.readString();
    }

    /**
     * Logs a bot in.
     * @param ticket The ticket.
     * @return Its session.
     */

    private Session logIn(String ticket) {
        Session bot = openGame();

        LoginProof.begin(bot.getChannel(), ServerKeys.current(), LoginProof.Role.GAME);
        BotController.logIn(bot, ticket);

        return bot;
    }

    /**
     * Brings one bot into the room.
     * @return Its session.
     */

    private Session addBot() {
        Session bot = logIn(ask(host));

        Assertions.assertSame(host, bot.getClient().getOwner());
        MembershipController.add(bot, party);

        return bot;
    }

    @Test
    @DisplayName("Only the host gets tickets, one for each free place")
    void testTickets() {
        Session guest = openGame();

        Assertions.assertEquals("", ask(guest));
        Assertions.assertEquals(BotConstants.TICKET_BYTES * 2, ask(host).length());
        Assertions.assertNotEquals("", ask(host));
        Assertions.assertEquals("", ask(host));
    }

    @Test
    @DisplayName("A ticket logs one bot in, into its owner's game alone")
    void testLogin() {
        String ticket = ask(host);
        Session bot = logIn(ticket), other = openGame();
        PartyController.create(other, "other", FAMILY, 1, 3);

        Assertions.assertTrue(bot.getName().startsWith(BotConstants.NAME_PREFIX));
        Assertions.assertFalse(bot.getInstallId().isEmpty());
        Assertions.assertNull(AdmissionRules.check(party, bot, 1, AdmissionStage.GRANTED));
        Assertions.assertNotNull(AdmissionRules.check(other.getParty(), bot, 1, AdmissionStage.GRANTED));
        Assertions.assertFalse(logIn(ticket).getClient().isBot());
        Assertions.assertFalse(logIn("").getClient().isBot());
    }

    @Test
    @DisplayName("A bot gives its place to a player, also in a running match")
    void testMakesRoom() {
        Session first = addBot(), second = addBot(), player = openGame(), late = openGame();
        Assertions.assertNotEquals(first.getName(), second.getName());
        Assertions.assertFalse(party.hasFreeSlot());

        MembershipController.join(player, party.getCode(), FAMILY, 1);
        Assertions.assertSame(party, player.getParty());
        Assertions.assertNull(first.getParty());
        Assertions.assertSame(party, second.getParty());

        party.setState(MatchState.STARTED, true);
        MembershipController.join(late, party.getCode(), FAMILY, 1);
        Assertions.assertSame(party, late.getParty());
        Assertions.assertNull(second.getParty());
    }

    @Test
    @DisplayName("A full room of twenty-four trades its bots for players, one by one, while it plays")
    void testFullRoom() {
        Party room = fillRoom().getParty();
        Assertions.assertEquals(24, room.getMembers().size());
        Assertions.assertEquals(7, countBots(room));
        Assertions.assertEquals("", ask(room.getHost()));
        room.setState(MatchState.STARTED, true);

        for (int bots = 6; bots >= 0; bots--) {
            Session late = openWide();

            MembershipController.join(late, room.getCode(), FAMILY, 1);
            Assertions.assertSame(room, late.getParty());
            Assertions.assertEquals(bots, countBots(room));
            Assertions.assertEquals(24, room.getMembers().stream().map(room::getSlot).distinct().count());
        }

        // Players never make room for each other.
        Session last = openWide();

        MembershipController.join(last, room.getCode(), FAMILY, 1);
        Assertions.assertNull(last.getParty());
        Assertions.assertEquals(24, room.getPlayers());
    }

    @Test
    @DisplayName("Two players on one console take the places of two bots")
    void testTwoPlayers() {
        Party room = fillRoom().getParty();
        Session pair = openWide();

        MembershipController.join(pair, room.getCode(), FAMILY, 2);
        Assertions.assertSame(room, pair.getParty());
        Assertions.assertEquals(5, countBots(room));
        Assertions.assertEquals(24, room.getPlayers());
    }

    @Test
    @DisplayName("Bots leave with their owner and never host")
    void testOwnerLeaves() {
        Session bot = addBot(), player = openGame();
        MembershipController.join(player, party.getCode(), FAMILY, 1);

        MembershipController.leave(host);
        Assertions.assertNull(bot.getParty());
        Assertions.assertSame(player, party.getHost());
    }

    @Test
    @DisplayName("A bot neither votes on game data nor comes back after a drop")
    void testRights() {
        Session bot = addBot();
        bot.getClient().enableDataChecks();

        Assertions.assertFalse(bot.getClient().hasDataChecks());
        Assertions.assertFalse(bot.getClient().canResume());
        ResumeController.suspend(bot, Clock.now());
        Assertions.assertNull(bot.getParty());
    }
}
