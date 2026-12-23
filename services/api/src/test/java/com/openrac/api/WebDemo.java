package com.openrac.api;

import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.system.Environment;
import com.openrac.server.Engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * A playground for the website on loopback: a game server, hub, mod store and API over disposable data.
 */

public final class WebDemo {
    private static final String HOST = LoopbackPorts.HOST;
    private final Path root = Files.createTempDirectory(Path.of("/tmp"), "rac-web-");
    private final LoopbackPorts ports = LoopbackPorts.find();
    private final String origin = System.getenv().getOrDefault("WEB_ORIGIN", "http://localhost:3000");
    private final String password = Secrets.createToken();

    /**
     * @throws IOException If the demo's folder or ports cannot be reserved.
     */

    private WebDemo() throws IOException {}

    /**
     * @param args No arguments. WEB_ORIGIN selects the local site's origin.
     * @throws Exception If a listener or the demo's data cannot start.
     */

    public static void main(String[] args) throws Exception {
        WebDemo demo = new WebDemo();
        demo.loadSettings();
        demo.start();
        demo.waitForStop();
        System.exit(0);
    }

    /**
     * Points every setting at loopback and the demo's own folder.
     * @throws IOException If the default settings cannot be copied.
     */

    private void loadSettings() throws IOException {
        Files.copy(Path.of(".env.defaults"), root.resolve(".env.defaults"));
        System.setProperty("env.dir", root.toString());
        Environment.load(new String[]{"--mode", "all", "--host", HOST, "--api-bind", HOST, "--port", "" + ports.game(), "--hub-port", "" + ports.hub(),
                "--api-port", "" + ports.api(), "--http-port", "" + ports.mods(), "--api-trusted-proxies", HOST, "--web-origin", origin,
                "--server-name", "Practice", "--server-password", "", "--database-url", "",
                "--names-index", root.resolve("index.mv").toString(), "--moderation-dir", root.resolve("moderation").toString(),
                "--names-export", root.resolve("names").toString(), "--result-file", root.resolve("results.mv").toString(),
                "--modset-file", root.resolve("mods.bin").toString(), "--tls-directory", root.resolve("tls").toString(),
                "--tls-cert", "", "--tls-key", "", "--identity-key", "", "--hub-tls-cert", "", "--names-import", "", "--names-snapshot", "",
                "--home-mirrors", "", "--home-authorities", "", "--ban-lists", "", "--admin-keys", "", "--official-hub", "false",
                "--region-report-seconds", "1", "--region-host", HOST, "--allow-plain", "false"});
    }

    /**
     * Starts the server with its hub and API, fills them, and says where everything is.
     * @throws IOException If the password file cannot be written.
     */

    private void start() throws IOException {
        System.out.println("Loopback ports for hub " + ports.hub() + ", game TCP/UDP " + ports.game() + ", mod sets " + ports.mods() + ", API " + ports.api());
        Path passwordFile = Files.createFile(root.resolve("demo-password"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(passwordFile, password);
        passwordFile.toFile().deleteOnExit();

        Engine server = new Engine();
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "demo-shutdown"));

        try {
            server.start(HOST, ports.game());
            server.startModSets(HOST, ports.mods());
            new WebDemoData(server.getServices().getApi(), password).insert();
        } catch (Exception failure) {
            System.err.println("Demo startup failed. " + failure.getClass().getSimpleName());
            System.exit(1);
        }

        System.out.println("Site origin " + origin + "  API https://" + HOST + ":" + ports.api());
        System.out.println("API certificate " + root.resolve("tls/api/public/cert.pem"));
        System.out.println("Players Nick, Clank and River. Staff Cedar (owner), Maple (admin), Moss (moderator), Fern (viewer).");
        System.out.println("Shared temporary password file " + passwordFile + ". Staff enroll an authenticator at first sign-in.");
    }

    /**
     * Runs until the stop file appears or the Gradle process that started it ends.
     * @throws InterruptedException If the wait is interrupted.
     */

    private void waitForStop() throws InterruptedException {
        Path stop = root.resolve("stop");
        stop.toFile().deleteOnExit();
        System.out.println("Stop demo " + ProcessHandle.current().pid() + " with Ctrl+C or create " + stop);
        ProcessHandle parent = ProcessHandle.current().parent().filter(ProcessHandle::isAlive).orElse(null);

        while (!Files.exists(stop) && (parent == null || parent.isAlive())) Thread.sleep(500);
    }
}
