package com.openrac.server.net;

import io.netty.channel.EventLoop;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.EventExecutor;

import com.openrac.api.model.LiveFeed;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.Engine;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.net.api.LocalFeed;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Local-only game and voice exerciser. It cannot choose a remote destination. */

public final class RelayLoad implements AutoCloseable {
    private static final long SECOND = 1_000_000_000L;
    private static final long FRAME = SECOND / 25;
    private static final ThreadMXBean cpu = ManagementFactory.getThreadMXBean();
    private final List<LoadBot> bots = new ArrayList<>();
    private final List<Long> workers = new ArrayList<>();
    private final Selector selector = Selector.open();
    private final SSLContext tls;
    private final int port;

    private RelayLoad(int port, Path directory) throws Exception {
        this.port = port;
        tls = trust(directory.resolve("server/public/cert.pem"));
    }

    /**
     * Trust one certificate and no other.
     * @param certificate The test certificate.
     * @return A context pinned to it.
     */

    static SSLContext trust(Path certificate) throws Exception {
        KeyStore pins = KeyStore.getInstance(KeyStore.getDefaultType());
        pins.load(null, null);
        try (InputStream input = Files.newInputStream(certificate)) {
            pins.setCertificateEntry("test", CertificateFactory.getInstance("X.509").generateCertificate(input));
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(pins);
        SSLContext tls = SSLContext.getInstance("TLSv1.3");
        tls.init(null, trust.getTrustManagers(), null);
        return tls;
    }

    /**
     * @param args Player count, simultaneous speakers per room, seconds. Or compare and seconds.
     * @throws Exception If the server or a checked delivery fails.
     */

    public static void main(String[] args) throws Exception {
        boolean compare = args.length > 0 && args[0].equals("compare");
        int count = compare ? 2 : args.length == 0 ? 100 : Integer.parseInt(args[0]);
        int talking = compare ? 0 : args.length < 2 ? 2 : Integer.parseInt(args[1]);
        int at = compare ? 1 : 2;
        int seconds = args.length > at ? Integer.parseInt(args[at]) : 4;
        if (!List.of(2, 8, 24, 100).contains(count) || talking < 0 || talking > 4 || seconds < 1 || seconds > 30)
            throw new IllegalArgumentException("Use 2, 8, 24 or 100 players, 0-4 speakers per room and 1-30 seconds.");

        Path directory = Files.createTempDirectory(Path.of("services/api/build"), "load-");
        int port = configure(directory);
        Engine server = new Engine();
        try {
            server.start("127.0.0.1", port);
            if (compare) {
                byte[] tcp = trial(port, directory, seconds, true);
                byte[] udp = trial(port, directory, seconds, false);
                LoadBot.require(Arrays.equals(tcp, udp), "Results differ");
                System.out.println("Both peers received identical reliable match results.");
            } else try (RelayLoad run = new RelayLoad(port, directory)) {
                run.join(count, talking);
                boolean voiceOnly = args.length > 3 && args[3].equals("voice");
                run.load(seconds, voiceOnly);
                if (voiceOnly) LoadBot.measureCodec();
                signatures();
            }
        } finally {
            server.stop();
        }
    }

    /** The short loopback tests use the same isolated TLS and party configuration. */

    static int configure(Path directory) throws IOException {
        int port = findPort();
        Environment.load(getSettings(port, directory, 104, 13));
        Log.setLevel(Log.toLevel("warning"));
        return port;
    }

    /**
     * Ask the system for a port nobody has.
     * @return The port selected on loopback.
     */

    static int findPort() throws IOException {
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return free.getLocalPort();
        }
    }

    /**
     * The settings of a server that knows nobody, not even a hub, and takes many players from one address.
     * @param port The game port.
     * @param directory Where the run keeps its files.
     * @param connections The connection limit for this address.
     * @param rooms The room limit for this address.
     * @return The arguments for this run.
     */

    static String[] getSettings(int port, Path directory, int connections, int rooms) {
        return new String[]{"--mode", "standalone", "--hub-address", "127.0.0.1:1", "--port", Integer.toString(port), "--max-connections-per-address", Integer.toString(connections),
                "--max-games-per-ip", Integer.toString(rooms), "--lan-announce", "false",
                "--keep-alive-idle-seconds", "60", "--family-party-sizes", "rac3-60-1:24", "--tls-directory", directory.toString(), "--tls-key", "", "--tls-cert", "",
                "--database-url", "", "--result-file", directory.resolve("results.mv").toString(), "--names-index", directory.resolve("names.mv").toString(),
                "--names-snapshot", "", "--names-hub-key", "", "--allow-plain", "false", "--server-locked", "false", "--server-password", ""};
    }

    /** Send exactly the fixed voice boundary cases on one locally negotiated link. */

    static void voiceLimits(int port, Path directory) throws Exception {
        try (RelayLoad run = new RelayLoad(port, directory)) {
            run.join(2, 1);
            run.bind();
            LoadBot speaker = run.bots.getFirst();
            LocalFeed feed = new LocalFeed();
            LoadBot.require(feed.sample(null).speakers().isEmpty(), "Speech before the first packet");
            speaker.voiceLimits();
            long deadline = System.nanoTime() + SECOND * 2;
            while (SessionController.get(speaker.id).getMetrics().getCount(Counter.VOICE) < 2 && System.nanoTime() < deadline) Thread.sleep(5);
            LoadBot.require(SessionController.get(speaker.id).getMetrics().getCount(Counter.VOICE) == 2, "Unexpected voice count");
            LiveFeed.Sample sample = feed.sample(null);
            LoadBot.require(sample.speakers().equals(List.of(SessionController.get(speaker.id).getName())), "Missing speaker");
            LoadBot.require(sample.udp() && sample.incoming() > 0, "Missing UDP traffic");
            LoadBot.require(feed.sample(null).speakers().isEmpty(), "Stale speaker");
            feed.stop();
        }
    }

    /** Release real sockets, including partially constructed rooms. */

    @Override
    public void close() throws IOException {
        for (LoadBot bot : bots) bot.close();
        selector.close();
    }

    /** Fill consecutive eights with a partial last room, or one wide test room. */

    private void join(int total, int speakers) throws Exception {
        int width = total == 24 ? 24 : 8;
        while (bots.size() < total) {
            int count = Math.min(width, total - bots.size());
            List<LoadBot> room = new ArrayList<>();
            String code = "";
            for (int seat = 0; seat < count; seat++) {
                LoadBot bot = new LoadBot(tls, port, selector, width);
                bots.add(bot);
                room.add(bot);
                bot.login(bots.size());
                bot.speaker = seat < speakers;
                code = bot.join(code);
            }
            room.getFirst().start(count);
            for (int i = 0; i < count; i++) {
                LoadBot bot = room.get(i);
                bot.ready();
                bot.target = room.get((i + 1) % count).id;
                bot.origin = room.get((i + count - 1) % count).id;
                for (LoadBot member : room) if (member != bot && member.speaker) bot.sources.add(member.id);
            }
        }
        EventLoop loop = SessionController.get(bots.getFirst().id).getChannel().eventLoop();
        for (EventExecutor worker : loop.parent()) workers.add(worker.submit(() -> Thread.currentThread().threadId()).get());
        System.out.printf("bots=%d rooms=%d speakers=%d Netty workers=%d%n", total, (total + width - 1) / width,
                bots.stream().filter(bot -> bot.speaker).count(), workers.size());
    }

    /** Allow a bind, probe and a subsequent challenge echo before measuring. */

    private void bind() throws Exception {
        for (int pass = 0; pass < 3; pass++) {
            for (LoadBot bot : bots) bot.subscribe();
            drain(System.nanoTime() + 250_000_000L, new Sample());
        }
        for (LoadBot bot : bots)
            LoadBot.require(SessionController.get(bot.id).getDatagrams().getSecure().isConfirmed(System.nanoTime()), "Unconfirmed UDP path");
    }

    /** Run a paced movement stream per bot, staggering the packets within each tick. */

    private void play(int seconds, Sample sample, boolean voiceOnly) throws Exception {
        long start = System.nanoTime();
        for (int tick = 0; tick < 25 * seconds; tick++) {
            int index = 0;
            for (LoadBot bot : bots) {
                // Stagger keepalives so one tick need not carry every probe.
                if ((tick + index) % 10 == 0) bot.subscribe();

                if (!voiceOnly) bot.move(false);
                if (bot.speaker) sample.up += bot.speak();

                index++;
                if (index % 4 == 0 || index == bots.size()) drain(start + tick * FRAME + FRAME * index / bots.size(), sample);
            }
        }
    }

    /** Count only the named server event loops, excluding client work and GC. */

    private long serverCpu() {
        long sum = 0;
        for (long thread : workers) sum += cpu.getThreadCpuTime(thread);
        return sum;
    }

    /** The warmup pays for class loading and initial crypto provider setup. */

    private void load(int seconds, boolean voiceOnly) throws Exception {
        bind();
        play(1, new Sample(), voiceOnly);
        Sample sample = new Sample();
        sample.skip = 25;
        long client = cpu.getCurrentThreadCpuTime();
        long server = serverCpu();
        long started = System.nanoTime();
        play(seconds, sample, voiceOnly);
        double elapsed = (System.nanoTime() - started) / 1e9;
        double serverPercent = (serverCpu() - server) / 1e7 / elapsed;
        double botPercent = (cpu.getCurrentThreadCpuTime() - client) / 1e7 / elapsed / bots.size();
        drain(System.nanoTime() + 100_000_000L, sample);
        long expected = bots.stream().filter(bot -> bot.speaker).mapToLong(bot ->
                SessionController.get(bot.id).getParty().getMembers().size() - 1).sum() * 25 * seconds;
        System.out.printf(Locale.ROOT, "seconds=%.3f movement=%d/%d voice=%d/%d in=%.3f out=%.3f Mbit/s packetsOut=%.1f/s server=%.2f%% core bot=%.3f%% core%n",
                elapsed, sample.states, voiceOnly ? 0 : bots.size() * 25 * seconds, sample.voices, expected,
                sample.up * 8e-6 / elapsed, sample.down * 8e-6 / elapsed, sample.voices / elapsed, serverPercent, botPercent);
        LoadBot.require((voiceOnly || sample.states > 0) && (expected == 0 || sample.voices > 0), "No measured deliveries");
    }

    /** Drain ready sockets fairly, allowing a deadline even when packets disappear. */

    private void drain(long until, Sample sample) throws Exception {
        long left;
        while ((left = until - System.nanoTime()) > 0) {
            selector.select(Math.max(1, left / 1_000_000));
            for (SelectionKey key : selector.selectedKeys()) {
                LoadBot owner = (LoadBot) key.attachment();
                for (int n = 0; n < 64; n++) if (!owner.read(sample)) break;
            }
            selector.selectedKeys().clear();
        }
    }

    /** Compare receipt intervals under the host's actual link conditions, including Linux netem. */

    private static byte[] trial(int port, Path directory, int seconds, boolean tcp) throws Exception {
        try (RelayLoad run = new RelayLoad(port, directory)) {
            run.join(2, 0);
            if (!tcp) run.bind();

            LoadBot host = run.bots.getFirst();
            LoadBot peer = run.bots.getLast();
            Sample sample = new Sample();
            FutureTask<Void> receiver = new FutureTask<>(() -> {
                for (int tick = 0; tick < seconds * 25; tick++) {
                    InputBuffer state = peer.until(Packets.RELAY_STATE);
                    LoadBot.require(state.size() == 48 && state.buffer().getInt(state.buffer().position() + 8) == host.id, "Invalid TCP move");
                    sample.arrival(peer.id);
                }
                return null;
            });
            if (tcp) Thread.ofPlatform().daemon().start(receiver);

            long start = System.nanoTime();
            for (int tick = 0; tick < seconds * 25; tick++) {
                if (!tcp && tick % 10 == 0) {
                    host.subscribe();
                    peer.subscribe();
                }
                host.move(tcp);
                run.drain(start + (tick + 1) * FRAME, sample);
            }
            if (tcp) receiver.get(8, TimeUnit.SECONDS);
            else run.drain(System.nanoTime() + 500_000_000L, sample);

            LoadBot.require(sample.states >= 2, "Not enough movement samples");
            System.out.printf(Locale.ROOT, "%s delivered=%d/%d longestGapMs=%.2f%n", tcp ? "TCP" : "UDP", sample.states, seconds * 25, sample.longest / 1e6);
            // Reliable typed channel five is the retail game-over broadcast.
            byte[] result = new byte[108];
            result[0] = 10;
            result[1] = 0x40;
            result[2] = 2;
            result[3] = 5;
            result[4] = 1;
            result[16] = (byte) 0x82;
            result[36] = 3;
            host.send(new RelayPacket(NetworkConstants.BROADCAST, result));
            InputBuffer received = peer.until(Packets.RELAY);
            LoadBot.require(received.readInt() == host.id, "Unexpected result publisher");
            byte[] confirmed = received.readRemainingBytes();
            LoadBot.require(Arrays.equals(result, confirmed), "Wrong game result");
            return confirmed;
        }
    }

    /** Measure local proof verification separately from signing, network and account lookup. */

    private static void signatures() throws Exception {
        ServerKey server = TestKeys.create();
        ServerKey device = TestKeys.create();
        EmbeddedChannel client = new EmbeddedChannel();
        long elapsed = 0;
        for (int attempt = 0; attempt < 120; attempt++) {
            LoginProof.begin(client, server, LoginProof.Role.GAME);
            OutgoingPacket request = client.readOutbound();
            InputBuffer message = new InputBuffer(request.toByteArray());
            message.readUnsignedShort();
            String answer = TestKeys.answer(message.readStrictString(1024), server.publicKey(), device, "", false);
            long before = System.nanoTime();
            LoadBot.require(LoginProof.consume(client, answer) != null, "Login proof rejected");
            if (attempt >= 20) elapsed += System.nanoTime() - before;
        }
        client.finishAndReleaseAll();
        System.out.printf(Locale.ROOT, "Login.consume mean over 100 proofs %.3f ms%n", elapsed / 1e8);
    }

    /** Count complete frames and the longest gap between successive movements per recipient. */

    static final class Sample {
        private final Map<Integer, Long> previous = new HashMap<>();
        int skip;
        long states;
        long longest;
        long voices;
        long up;
        long down;

        void arrival(int id) {
            states++;
            long now = System.nanoTime();
            Long prior = previous.put(id, now);
            if (prior != null) longest = Math.max(longest, now - prior);
        }
    }
}
