package com.openrac.api;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.database.Sql;
import com.openrac.hub.stats.StatsController;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.model.GameResult;
import com.openrac.server.Server;
import com.openrac.system.Environment;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Loopback-only playground using disposable data and the normal administration listeners. */

public final class WebDemo {
    private static final String HOST = "127.0.0.1";

    /**
     * @param args No arguments. WEB_ORIGIN selects the local site origin.
     * @throws Exception If a listener or fixture cannot start.
     */

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("/tmp"), "rac-web-");
        Files.copy(Path.of(".env.defaults"), root.resolve(".env.defaults"));
        System.setProperty("env.dir", root.toString());
        List<Integer> ports = ports();
        int game = ports.get(0), hub = ports.get(1), api = ports.get(2), panel = ports.get(3), mods = ports.get(4);
        String origin = System.getenv().getOrDefault("WEB_ORIGIN", "http://localhost:3000");
        Environment.load(new String[]{"--mode", "all", "--host", HOST, "--api-bind", HOST, "--admin-web-bind", HOST,
                "--port", "" + game, "--hub-port", "" + hub, "--api-port", "" + api, "--admin-web-port", "" + panel, "--http-port", "" + mods,
                "--api-trusted-proxies", HOST, "--web-origin", origin, "--server-name", "Practice", "--server-password", "", "--database-url", "",
                "--names-index", root.resolve("index.mv").toString(), "--moderation-dir", root.resolve("moderation").toString(),
                "--names-export", root.resolve("names").toString(), "--result-file", root.resolve("results.mv").toString(),
                "--modset-file", root.resolve("mods.bin").toString(), "--tls-directory", root.resolve("tls").toString(),
                "--tls-cert", "", "--tls-key", "", "--identity-key", "", "--hub-tls-cert", "", "--names-import", "", "--names-snapshot", "",
                "--home-mirrors", "", "--home-authorities", "", "--ban-lists", "", "--admin-keys", "", "--official-hub", "false",
                "--region-report-seconds", "1", "--region-host", HOST, "--allow-plain", "false"});
        System.out.println("Loopback ports for hub " + hub + ", game TCP/UDP " + game + ", mod sets " + mods + ", API " + api + ", panel " + panel);
        String password = Factors.token();
        Path file = Files.createFile(root.resolve("demo-password"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(file, password);
        file.toFile().deleteOnExit();
        Server server = new Server();
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "demo-shutdown"));
        try {
            server.start(HOST, game);
            server.startModSets(HOST, mods);
            seed(server.getApi(), password);
        } catch (Exception failure) {
            System.err.println("Demo startup failed. " + failure.getClass().getSimpleName());
            System.exit(1);
        }
        System.out.println("Site origin " + origin + "  API https://" + HOST + ":" + api + "  Panel https://" + HOST + ":" + panel + "/admin/");
        System.out.println("API certificate " + root.resolve("tls/api/public/cert.pem"));
        System.out.println("Players Nick, Clank and River. Staff Cedar (owner), Maple (admin), Moss (moderator), Fern (viewer).");
        System.out.println("Shared temporary password file " + file + ". Staff enroll an authenticator at first sign-in.");
        Path stop = root.resolve("stop");
        stop.toFile().deleteOnExit();
        System.out.println("Stop demo " + ProcessHandle.current().pid() + " with Ctrl+C or create " + stop);
        ProcessHandle parent = ProcessHandle.current().parent().filter(ProcessHandle::isAlive).orElse(null);
        while (!Files.exists(stop) && (parent == null || parent.isAlive())) Thread.sleep(500);
        System.exit(0);
    }

    /** Hold distinct TCP ports while checking that UDP is free too. */

    private static List<Integer> ports() throws IOException {
        InetAddress local = InetAddress.getByName(HOST);
        List<ServerSocket> sockets = new ArrayList<>();
        try {
            while (sockets.size() < 5) {
                ServerSocket tcp = new ServerSocket(0, 1, local);
                try (DatagramSocket udp = new DatagramSocket(tcp.getLocalPort(), local)) {
                    sockets.add(tcp);
                } catch (SocketException occupied) {
                    tcp.close();
                }
            }
            return sockets.stream().map(ServerSocket::getLocalPort).toList();
        } finally {
            for (ServerSocket socket : sockets) socket.close();
        }
    }

    /** Use only public test records for bound launcher profiles. */

    private static void seed(Api api, String password) throws Exception {
        if (!api.storage.memory()) throw new IllegalStateException("Demo requires ephemeral storage.");

        MemoryAccountStore store = (MemoryAccountStore) AccountController.getStore();
        List<String> records = new String(WebDemo.class.getResourceAsStream("/public-records.txt").readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        Directory directory = AccountController.directory();
        long now = System.currentTimeMillis();
        List<String> players = List.of("Nick", "Clank", "River", "Cedar", "Maple", "Moss", "Fern");
        List<String> hashes = new ArrayList<>();
        for (String name : players) {
            String hash = WebAuth.hash(password);
            hashes.add(hash);
            store.register(name, hash);
            directory.reserve(name);
        }
        clan(directory, records, 0, 11, "Fireflies,FIREF", password, now / 1000);
        clan(directory, records, 10, 13, "Icebreakers,ICE", password, now / 1000);
        api.storage.changed();
        api.storage.sql.transaction(sql -> {
            Operators.lock(sql);
            for (int i = 0; i < players.size(); i++) {
                sql.update("INSERT INTO web_credentials VALUES (?, ?)", i + 1, hashes.get(i));
                sql.update("INSERT INTO web_profiles VALUES (?, 'public', 'public', 'public', true, ?)", i + 1, "Practice squad " + (i + 1));
            }
            List<Role> staff = List.of(Role.OWNER, Role.ADMIN, Role.MODERATOR, Role.VIEWER);
            for (int i = 0; i < staff.size(); i++) {
                Operators.change(sql, null, i + 4, staff.get(i), null, new Operators.Policy("", 0));
                Operators.audit(sql, "HOST", "GRANT", Integer.toString(i + 4), staff.get(i).wire(), "OK", HOST);
            }
            Moderation.mute(sql, UUID.randomUUID().toString(), 1, true, false, "Repeated lobby messages", 6, now, now + 3600000, "");
            Moderation.ban(sql, UUID.randomUUID().toString(), "ACCOUNT", "3", "Unsporting play", 5, now, now + AdminService.DAY, "");
            Moderation.mute(sql, UUID.randomUUID().toString(), 2, false, true, "Open microphone", 6, now - 7200000, now - 3600000, "");
            sql.update("UPDATE admin_settings SET max_players = 64 WHERE id = 1");
        });
        for (int i = 0; i < 6; i++) {
            List<GameResult.Player> roster = new ArrayList<>();
            for (int j = 0; j < players.size(); j++)
                roster.add(new GameResult.Player(j + 1, players.get(j), j % 2, 10 + i + j, i + 3, (j + 1) * (i + 1), j % 2 == i % 2));
            StatsController.memory().recordGame("LOCAL", "Practice", new GameResult("rac3-60-1", "Round " + (i + 1), i % 3, 40 + i, 420, i % 2, roster));
        }
        api.router.live.refreshPolicy();
    }

    /** Exercise actual key migration and signed clan creation. */

    static void clan(Directory directory, List<String> records, int start, int seed, String name, String password, long now) throws Exception {
        Change change = Change.read(records.get(start));
        ServerKey device = TestKeys.fixture(seed, change.value());
        directory.request("apply:" + records.get(start), "", now);
        directory.request("apply:" + records.get(start + 2), password, now);
        String command = "openrac-social-v1|" + change.root() + "|" + device.publicKey() + "|clan|1|" + name;
        directory.request("home:" + command + "|" + device.sign(command.getBytes(StandardCharsets.UTF_8)), "", now);
    }
}
