package com.openrac.server.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * A game server in a process of its own, on loopback, so that what it costs is only its own. Any
 * jar can be started, which compares two versions with the same players.
 */

final class LoadServer implements AutoCloseable {
    private static final long STARTING = 30_000_000_000L; // Nanoseconds it may take to listen.

    private static final int STOP_SECONDS = 10; // Time to finish a normal shutdown.

    private final Path directory;
    private final Process process;
    private final InetSocketAddress address;
    private final Path certificate;

    /**
     * Starts it and waits until it listens.
     * @param plan What to run and for how many players.
     * @throws Exception If it does not come up.
     */

    LoadServer(LoadPlan plan) throws Exception {
        directory = Files.createTempDirectory("load-");

        int port = RelayLoad.findPort();
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:ActiveProcessorCount=" + plan.processors(), "-Dio.netty.bootstrap.extensions=serviceload"));

        // Without a jar the classes of this checkout run.
        if (plan.jar() == null) command.addAll(List.of("-cp", System.getProperty("java.class.path"), "com.openrac.server.Engine"));
        else command.addAll(List.of("-jar", plan.jar().toAbsolutePath().toString()));

        command.addAll(List.of(RelayLoad.getSettings(port, directory, plan.rooms() * plan.players() + 1, plan.rooms())));
        command.addAll(List.of("--host", "127.0.0.1", "--debug-level", "warning",
                "--http-port", Integer.toString(RelayLoad.findPort())));

        Path log = directory.resolve("server.log");

        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());

        // Each version has its own defaults beside its jar.
        if (plan.jar() != null) builder.directory(plan.jar().toAbsolutePath().getParent().toFile());

        address = new InetSocketAddress("127.0.0.1", port);
        certificate = directory.resolve("server/public/cert.pem");

        process = builder.start();

        try {
            waitForServer(log);
        } catch (Exception failure) {
            // A failed constructor has no owner to close it.
            try {
                close();
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }

            throw failure;
        }
    }

    /**
     * Stops it and removes its keys and files.
     * @throws Exception If it leaves some behind.
     */

    @Override
    public void close() throws Exception {
        process.destroy();

        try {
            // A stuck shutdown must not strand the load run.
            if (!process.waitFor(STOP_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
        } catch (InterruptedException interrupted) {
            process.destroyForcibly();
            throw interrupted;
        }

        try (Stream<Path> files = Files.walk(directory)) {
            // A folder has to be empty before it can go.
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    /**
     * Waits for the child to open its port.
     * @param log Where it writes its startup errors.
     * @throws Exception When the child fails or the wait is interrupted.
     */

    private void waitForServer(Path log) throws Exception {
        long started = System.nanoTime();

        while (!isListening()) {
            // Its log says why.
            if (!process.isAlive() || System.nanoTime() - started > STARTING) throw new IOException("The server did not start: " + Files.readString(log));

            Thread.sleep(50);
        }
    }

    /**
     * @return Whether it takes connections.
     */

    private boolean isListening() {
        // It writes the certificate before it listens.
        if (!Files.exists(certificate)) return false;

        try (Socket socket = new Socket()) {
            socket.connect(address, 1000);
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    /**
     * @param column A column of ps.
     * @return What it says about the server.
     * @throws IOException If the system has no ps.
     */

    private String ask(String column) throws IOException {
        Process ps = new ProcessBuilder("ps", "-o", column + "=", "-p", Long.toString(process.pid())).start();

        return new String(ps.getInputStream().readAllBytes()).trim();
    }

    /**
     * @return Where it listens.
     */

    InetSocketAddress getAddress() {
        return address;
    }

    /**
     * @return Its certificate.
     */

    Path getCertificate() {
        return certificate;
    }

    /**
     * @return The seconds of processor time it took so far, collecting garbage included.
     * @throws IOException If the system does not tell.
     */

    double getCpu() throws IOException {
        Optional<Duration> time = process.info().totalCpuDuration();

        // Java tells it on Linux, where ps counts only whole seconds.
        if (time.isPresent()) return time.get().toNanos() / 1e9;

        double seconds = 0;

        for (String part : ask("time").split(":")) seconds = 60 * seconds + Double.parseDouble(part);

        return seconds;
    }

    /**
     * @return Its memory in megabytes.
     * @throws IOException If the system does not tell.
     */

    long getMemory() throws IOException {
        return Long.parseLong(ask("rss")) / 1024;
    }
}
