package com.openrac.hub;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;

import com.openrac.common.database.stats.MemoryStatsDao;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.RegionsPacket;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.hub.worker.BackgroundWorker;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs the hub on its real pipeline with empty accounts and stats. The nested tests connect game servers and
 * clients to it.
 */

public abstract class HubFlow {
    protected static final String FAMILY = "rac3-pal-1";

    private final List<Peer> peers = new ArrayList<>();

    /**
     * Gives each test empty accounts and stats, worked on the calling thread.
     */

    @BeforeEach
    public void resetStorage() {
        AccountController.setStorage(createStorage());
        StatsController.setStats(createStats());
        BackgroundWorker.setExecutor(Runnable::run);
    }

    /**
     * Closes every peer, which also takes their servers off the list, and puts the memory stores back.
     */

    @AfterEach
    public void closePeers() {
        for (Peer peer : peers) peer.channel.close();

        AccountController.setStorage(new MemoryHubStorage());
        StatsController.setStats(new MemoryStatsDao());
    }

    /**
     * @return Where the accounts under test are kept.
     */

    protected HubStorage createStorage() {
        return new MemoryHubStorage();
    }

    /**
     * @return Where the stats under test are kept.
     */

    protected StatsDao createStats() {
        return new MemoryStatsDao();
    }

    /**
     * @return A new connection to the hub.
     */

    protected Peer connect() {
        Peer peer = new Peer();

        peers.add(peer);

        return peer;
    }

    /**
     * @param name The display name.
     * @return A client that said hello.
     */

    protected Peer connectGuest(String name) {
        Peer peer = connect();

        peer.hello(name);

        return peer;
    }

    /**
     * Asks for the regions and reads them.
     * @param guest The client asking.
     * @return Each region's port by its name.
     */

    protected static Map<String, Integer> readRegions(Peer guest) {
        guest.send(new RegionsPacket(FAMILY));

        InputBuffer payload = guest.receive(Packets.REGIONS);
        Map<String, Integer> found = new HashMap<>();
        int count = payload.readUnsignedByte();

        for (int i = 0; i < count; i++) {
            String name = payload.readString();

            Assertions.assertEquals("", payload.readString());
            found.put(name, payload.readInt());
            payload.readInt();
        }

        return found;
    }

    /**
     * Logs in and reads the answer.
     * @param guest The client logging in.
     * @param name The account name.
     * @param password The password.
     * @return The LOGGED_IN payload after its opcode.
     */

    protected static InputBuffer login(Peer guest, String name, String password) {
        guest.send(new AccountPacket(name, password));

        InputBuffer payload = guest.receive(Packets.ACCOUNT);

        Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(payload.readUnsignedByte()));

        return payload;
    }
}
