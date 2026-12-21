package com.openrac.hub.accounts.identity;

import com.openrac.hub.accounts.AccountController;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The hub writes only public records. A separate bot replays them before publication.
 */

public final class NameArchive {
    /**
     * Scheduled by the hub, without any repository credentials.
     * @param folder The hub's public export directory.
     */

    public static void export(Path folder) {
        Directory directory = AccountController.directory();

        // An unconfigured hub cannot sign checkpoints.
        if (directory == null) return;

        try {
            write(directory.getLog(), directory.getKey(), folder, Instant.now());
        } catch (IOException | RuntimeException exception) {
            Log.warning("Name export failed. Keeping the previous public files.");
        }
    }

    /**
     * Writes UTC monthly files and a checkpoint once each month.
     * @param log Public log.
     * @param key Hub ordering key.
     * @param folder Export directory.
     * @param now Publication time.
     * @throws IOException If the export cannot be written.
     */

    public static void write(NameLog log, ServerKey key, Path folder, Instant now) throws IOException {
        Files.createDirectories(folder);
        String current = month(now);
        Path snapshot = folder.resolve(current + ".snapshot");
        List<String> checkpoint = List.of();
        long size;

        synchronized (log) {
            size = log.size();
            // A checkpoint must have the same head as the export.
            if (!Files.exists(snapshot)) checkpoint = log.snapshot(key, now.getEpochSecond());
        }

        List<String> lines = new ArrayList<>();
        String part = "";

        for (long index = 1; index <= size; index++) {
            String entry = log.entry(index);
            String next = month(Instant.ofEpochSecond(Long.parseLong(entry.split(":", 5)[3])));

            // Include entries between the final hourly run and midnight.
            if (!part.equals(next)) {
                Path previous = folder.resolve(part + ".log");

                // Unchanged month files are not rewritten.
                if (!lines.isEmpty() && (!Files.exists(previous) || !Files.readAllLines(previous).equals(lines))) publish(previous, lines);
                lines.clear();
                part = next;
            }

            lines.add(entry);
        }

        // Publish the last month before making its checkpoint visible.
        if (!lines.isEmpty()) publish(folder.resolve(part + ".log"), lines);

        // The checkpoint is empty once this month already has one.
        if (!checkpoint.isEmpty()) publish(snapshot, checkpoint);
    }

    /**
     * @param instant Entry or export time.
     * @return UTC month used in file names.
     */

    private static String month(Instant instant) {
        return YearMonth.from(instant.atZone(ZoneOffset.UTC)).toString();
    }

    /**
     * @param destination Public file.
     * @param lines Complete replacement.
     * @throws IOException If the atomic replacement fails.
     */

    private static void publish(Path destination, List<String> lines) throws IOException {
        Path temporary = Files.createTempFile(destination.getParent(), ".names", ".tmp");

        try {
            Files.write(temporary, lines);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Replays a staged copy, including every signature and checkpoint anchor.
     * @param args Public folder, pinned hub key and optional administrator keys.
     * @throws IOException If a file cannot be read.
     */

    public static void main(String[] args) throws IOException {
        // Administrator keys are optional on the command line.
        Environment.load(new String[] {"--names-admins", args.length > 2 ? args[2] : ""});
        try (NameLog verified = new NameLog(args[1], Directory.admins(), null)) {
            replay(verified, Path.of(args[0]), args[1]);
        }
    }

    /**
     * @param verified Empty index receiving the entire archive in order.
     * @param folder Restored public monthly files.
     * @param pin Expected hub public key.
     * @throws IOException If any file is unreadable.
     */

    static void replay(NameLog verified, Path folder, String pin) throws IOException {
        Change.require(PlayerKeys.valid(pin), "hub");
        try (Stream<Path> files = Files.list(folder)) {
            List<Path> parts = files.sorted().toList();

            for (Path part : parts) {
                // Git metadata and checkpoints are outside the sequence.
                if (!part.getFileName().toString().matches("[0-9]{4}-[0-9]{2}\\.log")) continue;

                try (BufferedReader reader = Files.newBufferedReader(part)) {
                    String line;

                    while ((line = reader.readLine()) != null) {
                        verified.accept(line);
                        String expected = month(Instant.ofEpochSecond(Long.parseLong(line.split(":", 5)[3]))) + ".log";

                        Change.require(expected.equals(part.getFileName().toString()), "month");
                    }
                }
            }

            for (Path part : parts) {
                // A signed checkpoint must also match the replayed prefix.
                if (!part.getFileName().toString().endsWith(".snapshot")) continue;

                try (NameLog checkpoint = new NameLog(pin, Directory.admins(), null)) {
                    checkpoint.restore(Files.readAllLines(part));

                    // A checkpoint may not claim more entries than replayed.
                    if (checkpoint.size() > 0) Change.require(checkpoint.size() <= verified.size()
                            && PlayerKeys.hash(verified.entry(checkpoint.size())).equals(checkpoint.hash()), "checkpoint");
                }
            }
        }
    }
}
