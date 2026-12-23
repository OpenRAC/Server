package com.openrac.hub.controllers;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.stats.PostgresStatsDao;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.database.stats.TotalsRow;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.net.packets.out.StatsPacket;
import com.openrac.hub.HubFlow;
import com.openrac.hub.Peer;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.database.PostgresHubStorage;
import com.openrac.hub.database.TestDatabase;

import java.util.List;
import java.util.UUID;

/**
 * Logs in, checks tokens and reports games against a real database.
 */

public class DatabaseLoginTests extends HubFlow {
    private static Database database;
    private static HubStorage storage;
    private static StatsDao stats;

    /**
     * Opens the test database, or skips every test.
     */

    @BeforeAll
    public static void openDatabase() {
        database = TestDatabase.open();

        Sql sql = new Sql(database.getPool());

        storage = new PostgresHubStorage(sql);
        stats = new PostgresStatsDao(sql);
    }

    /**
     * Closes the pool, if one opened.
     */

    @AfterAll
    public static void closeDatabase() {
        // A skipped run opened nothing.
        if (database != null) database.close();
    }

    /**
     * @return The accounts in the database.
     */

    @Override
    protected HubStorage createStorage() {
        return storage;
    }

    /**
     * @return The stats in the database.
     */

    @Override
    protected StatsDao createStats() {
        return stats;
    }

    /**
     * Says hello and logs in on a new connection, which registers an unknown name.
     * @param name The account name.
     * @return The LOGGED_IN payload after its opcode.
     */

    private InputBuffer register(String name) {
        return login(connectGuest(name), name, "lombax");
    }

    @Nested
    @DisplayName("Login Tests")
    class LoginTests {

        @Test
        @DisplayName("A first login registers in the database, and a game server verifies its token")
        public void testLoginAndVerify() {
            String name = "D" + UUID.randomUUID().toString().substring(0, 8);
            InputBuffer first = register(name);
            long id = first.readLong();

            first.readString();

            String token = first.readString();

            Assertions.assertEquals(1, first.readUnsignedByte());
            Assertions.assertEquals(id, storage.getAccounts().find(name).id());

            InputBuffer again = register(name.toLowerCase());

            Assertions.assertEquals(id, again.readLong());

            Peer server = connect();

            server.register("US", 7800);
            server.send(new HubPacket(7, token));

            InputBuffer verified = server.receiveHub(Opcodes.Hub.VERIFIED);

            Assertions.assertEquals(7, verified.readInt());
            Assertions.assertEquals(id, verified.readLong());
            Assertions.assertEquals(name, verified.readString());
        }

        @Test
        @DisplayName("A wrong password is refused against the stored hash")
        public void testWrongPassword() {
            String name = "W" + UUID.randomUUID().toString().substring(0, 8);

            register(name);

            Peer thief = connectGuest("Nefarious");

            thief.send(new AccountPacket(name, "robots"));

            Assertions.assertEquals(Opcodes.Error.WRONG_PASSWORD, thief.receiveError());
        }

        @Test
        @DisplayName("A game result a server reports reaches the database's totals")
        public void testResult() {
            String name = "R" + UUID.randomUUID().toString().substring(0, 8);
            Peer player = connectGuest(name);
            long id = login(player, name, "lombax").readLong();
            Peer server = connect();

            server.register("DE", 7801);

            GameResult.Player winner = new GameResult.Player(id, name, 0, 7, 1, 700, true);

            server.send(new HubPacket(Opcodes.Hub.RESULT, new GameResult(FAMILY, "Siege", 2, 41, 600, 0, List.of(winner)).serialize()));

            OutputBuffer request = new OutputBuffer();

            request.writeString(FAMILY);
            request.writeLong(id);
            player.send(new StatsPacket(Opcodes.Stats.TOTALS, request));

            InputBuffer totals = player.receive(Packets.STATS);

            Assertions.assertEquals(Opcodes.Stats.TOTALS, Opcodes.Stats.get(totals.readUnsignedByte()));
            Assertions.assertEquals(id, totals.readLong());
            Assertions.assertEquals(FAMILY, totals.readString());
            Assertions.assertEquals(new TotalsRow(1, 1, 7, 1, 700), stats.findTotals(id, FAMILY));
        }
    }
}
