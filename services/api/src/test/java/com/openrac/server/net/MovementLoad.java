package com.openrac.server.net;

import com.google.gson.GsonBuilder;

import com.openrac.common.system.constants.CapabilityConstants;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.net.ssl.SSLContext;

/**
 * Plays whole matches as the game's clients do, everybody's movement and events to everybody else,
 * over a line with loss and jitter, and measures what it costs and how late it comes.
 */

public final class MovementLoad implements AutoCloseable {
    private static final int EXTENSIONS = CapabilityConstants.EXT_SECURE_UDP | CapabilityConstants.EXT_VOICE | CapabilityConstants.EXT_RELAY_STATE
            | CapabilityConstants.EXT_STATE_REPEAT;
    private static final long SECOND = 1_000_000_000L;
    private static final int SMALL_ROOM = 8; // Up to here every tick goes out in any form.
    private static final int MADE_UP = 30; // Seconds of movement to repeat.

    private final LoadPlan plan;
    private final LoadReport report = new LoadReport();
    private final List<LoadLane> lanes = new ArrayList<>();
    private final List<LoadBot> bots = new ArrayList<>();
    private final Map<LoadBot, LoadStream> streams = new HashMap<>();

    /**
     * @param plan What to play.
     */

    private MovementLoad(LoadPlan plan) {
        this.plan = plan;
    }

    /**
     * Stops every player, even after an incomplete setup or a failed lane.
     * @throws Exception The first shutdown failure with any others attached.
     */

    @Override
    public void close() throws Exception {
        List<AutoCloseable> resources = new ArrayList<>();

        for (LoadStream stream : streams.values()) stream.close();
        for (LoadLane lane : lanes) resources.add(lane::end);
        resources.addAll(bots);
        closeAll(resources);
    }

    /**
     * Closes the lanes before the sockets they read.
     * @param resources The resources in shutdown order.
     * @throws Exception When at least one failed.
     */

    static void closeAll(List<AutoCloseable> resources) throws Exception {
        Exception failure = null;

        for (AutoCloseable resource : resources) {
            try {
                resource.close();
            } catch (Exception exception) {
                // The other lanes still need to stop.
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }

        // A broken run has no usable measurements.
        if (failure != null) throw failure;
    }

    /**
     * Plays one run and prints its row.
     * @param args The plan.
     * @throws Exception If a player is refused or hears something nobody sent.
     */

    public static void main(String[] args) throws Exception {
        LoadPlan plan = LoadPlan.parse(args);
        LoadReport.Result result = run(plan);

        System.out.println(result);
        // A table is read by people, the file by the next tool.
        if (plan.output() != null) Files.writeString(plan.output(), new GsonBuilder().setPrettyPrinting().create().toJson(result) + "\n");

        // The library that reads TLS keeps threads of its own.
        System.exit(0);
    }

    /**
     * Plays one run, on a server of its own unless the plan names one.
     * @param plan What to play.
     * @return The results.
     * @throws Exception If a player is refused or hears something nobody sent.
     */

    static LoadReport.Result run(LoadPlan plan) throws Exception {
        MovementLoad load = new MovementLoad(plan);

        // A server that runs already costs its own machine.
        if (plan.server() != null) return load.play(plan.server(), plan.certificate(), null);

        try (LoadServer server = new LoadServer(plan)) {
            return load.play(server.getAddress(), server.getCertificate(), server);
        }
    }

    /**
     * Fills the rooms, plays and closes everything.
     * @param address Where the server listens.
     * @param certificate Its certificate.
     * @param server The server when it is ours, or null.
     * @return The results.
     * @throws Exception If a player cannot go on.
     */

    private LoadReport.Result play(InetSocketAddress address, Path certificate, LoadServer server) throws Exception {
        double cpu;
        long memory;

        try (this) {
            SSLContext tls = RelayLoad.trust(certificate);
            int count = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, plan.rooms());

            for (int i = 0; i < count; i++) lanes.add(new LoadLane(report));
            for (int room = 0; room < plan.rooms(); room++) fill(tls, address, room);

            long start = System.nanoTime() + SECOND;
            long from = start + plan.warmup() * SECOND;
            long to = from + plan.seconds() * SECOND;

            report.open(from, to);
            begin(start);
            waitUntil(from);

            // External runs have no local process counters.
            cpu = server == null ? 0 : server.getCpu();

            waitUntil(to);
            // Only a process of ours tells what it took.
            cpu = server == null ? -1 : server.getCpu() - cpu;

            // Missing memory figures use the same sentinel.
            memory = server == null ? -1 : server.getMemory();

            // What is on its way still counts.
            waitUntil(to + SECOND);
        }

        return report.getResult(plan, cpu, memory, lanes.stream().mapToLong(LoadLane::getVoices).sum());
    }

    /**
     * Fills one room and starts its match.
     * @param tls Trusts the server.
     * @param address Where it listens.
     * @param room The room's number.
     * @throws Exception If a player is refused.
     */

    private void fill(SSLContext tls, InetSocketAddress address, int room) throws Exception {
        LoadLane lane = lanes.get(room % lanes.size());
        List<LoadBot> members = new ArrayList<>();
        String code = "";

        // Everybody in one run speaks the same format.
        int extensions = plan.compact() ? EXTENSIONS | CapabilityConstants.EXT_STATE_COMPACT : EXTENSIONS;

        for (int seat = 0; seat < plan.players(); seat++) {
            LoadBot bot = new LoadBot(tls, address, lane.getSelector(), plan.width(), extensions);
            Random random = new Random(plan.seed() * 1_000_003 + bots.size());

            bots.add(bot);
            members.add(bot);
            bot.login(plan.first() + bots.size() - 1);
            bot.speaker = seat < plan.speakers();
            code = bot.join(code);
            bot.stream = new LoadStream(bot, lane, report, plan, getScript(random), seat, random);
            streams.put(bot, bot.stream);
        }

        members.getFirst().start(plan.players());

        for (LoadBot bot : members) {
            bot.ready();
            // Nobody hears himself.
            for (LoadBot other : members) if (other != bot && other.speaker) bot.sources.add(other.id);
        }
    }

    /**
     * Starts every player, each at its own moment of the tick.
     * @param start When the first one starts.
     */

    private void begin(long start) {
        Random random = new Random(plan.seed());

        for (int first = 0; first < bots.size(); first += plan.players()) {
            Map<Integer, LoadStream> room = new HashMap<>();

            for (LoadBot bot : bots.subList(first, first + plan.players())) room.put(bot.id, streams.get(bot));
            for (LoadStream stream : room.values()) stream.play(room, start + (long) (random.nextDouble() * 4 * LoadScript.TICK));
        }

        lanes.forEach(Thread::start);
    }

    /**
     * Waits, unless a player had to stop.
     * @param time Until when.
     * @throws InterruptedException If the wait is cut short.
     */

    private void waitUntil(long time) throws InterruptedException {
        while (time - System.nanoTime() > 0 && lanes.stream().allMatch(LoadLane::isPlaying)) Thread.sleep(20);
    }

    /**
     * @param random The player's random numbers.
     * @return What a player sends.
     * @throws IOException If the recording cannot be read.
     */

    private LoadScript getScript(Random random) throws IOException {
        return plan.movement() == null ? LoadScript.create(MADE_UP, plan.compact() || plan.players() <= SMALL_ROOM, random) : LoadScript.read(plan.movement());
    }
}
