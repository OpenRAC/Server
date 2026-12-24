package com.openrac.hub.directory;

import com.openrac.common.utils.HashUtils;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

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
 * The public copy of the name log: one file per UTC month, and a signed checkpoint each month. The
 * hub writes only public records, and anybody can replay them.
 */

public final class PublicArchive {
    private static final String LOG_SUFFIX = ".log";
    private static final String CHECKPOINT_SUFFIX = ".snapshot";
    private static final String INDEX = "index.txt";
    private static final String PART = "[0-9]{4}-[0-9]{2}\\.(log|snapshot)";

    private PublicArchive() {}

    /**
     * Writes UTC monthly files and a checkpoint once each month.
     * @param log Public log.
     * @param key Hub ordering key.
     * @param folder Export directory.
     * @param now Publication time.
     * @throws IOException If the export cannot be written.
     */

    public static void write(NameLog log, ServerKey key, Path folder, Instant now) throws IOException {
        Path checkpoint = folder.resolve(getMonth(now) + CHECKPOINT_SUFFIX);
        List<String> snapshot = List.of();
        long size;

        Files.createDirectories(folder);

        synchronized (log) {
            size = log.getSize();
            // A checkpoint must have the same head as the export.
            if (!Files.exists(checkpoint)) snapshot = log.createSnapshot(key, now.getEpochSecond());
        }

        writeMonths(log, size, folder);

        // The checkpoint is empty once this month already has one.
        if (!snapshot.isEmpty()) publish(checkpoint, snapshot);

        // Written last, so a download never lists a file that is still changing.
        writeIndex(folder);
    }

    /**
     * Lists every monthly file with its SHA-256 digest and size, for copies over HTTPS.
     * @param folder Export directory.
     * @throws IOException If the export cannot be read or written.
     */

    private static void writeIndex(Path folder) throws IOException {
        List<String> lines = new ArrayList<>();
        List<Path> files;

        try (Stream<Path> listing = Files.list(folder)) {
            files = listing.filter(file -> file.getFileName().toString().matches(PART)).sorted().toList();
        }

        for (Path file : files) {
            byte[] bytes = Files.readAllBytes(file);

            lines.add(HashUtils.toHex(bytes) + " " + bytes.length + " " + file.getFileName());
        }

        publish(folder.resolve(INDEX), lines);
    }

    /**
     * @param log Public log.
     * @param size The last entry to write.
     * @param folder Export directory.
     * @throws IOException If the export cannot be written.
     */

    private static void writeMonths(NameLog log, long size, Path folder) throws IOException {
        List<String> lines = new ArrayList<>();
        String month = "";

        for (long number = 1; number <= size; number++) {
            String entry = log.getEntry(number);
            String next = getMonth(LogEntry.readTime(entry));

            // Include entries between the final hourly run and midnight.
            if (!month.equals(next)) {
                Path previous = folder.resolve(month + LOG_SUFFIX);

                // Unchanged month files are not rewritten.
                if (!lines.isEmpty() && (!Files.exists(previous) || !Files.readAllLines(previous).equals(lines))) publish(previous, lines);
                lines.clear();
                month = next;
            }

            lines.add(entry);
        }

        // Publish the last month before making its checkpoint visible.
        if (!lines.isEmpty()) publish(folder.resolve(month + LOG_SUFFIX), lines);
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
     * Replays an archive, including every signature and checkpoint anchor.
     * @param log An empty log receiving the entire archive in order.
     * @param folder The public monthly files.
     * @param hub The expected hub public key.
     * @throws IOException If any file is unreadable.
     */

    public static void replay(NameLog log, Path folder, String hub) throws IOException {
        List<Path> files;

        Refusal.HUB.unless(PlayerKeys.isValid(hub));

        try (Stream<Path> listing = Files.list(folder)) {
            files = listing.sorted().toList();
        }

        for (Path file : files) {
            // Git metadata and checkpoints are outside the sequence.
            if (file.getFileName().toString().matches("[0-9]{4}-[0-9]{2}\\.log")) replayMonth(log, file);
        }

        for (Path file : files) {
            // A signed checkpoint must also match the replayed prefix.
            if (file.getFileName().toString().endsWith(CHECKPOINT_SUFFIX)) verifyCheckpoint(log, file, hub);
        }
    }

    /**
     * @param log The log so far.
     * @param file The next month.
     * @throws IOException If the file is unreadable.
     */

    private static void replayMonth(NameLog log, Path file) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                log.accept(line);
                Refusal.MONTH.unless(file.getFileName().toString().equals(getMonth(LogEntry.readTime(line)) + LOG_SUFFIX));
            }
        }
    }

    /**
     * @param log The replayed log.
     * @param file A checkpoint.
     * @param hub The expected hub public key.
     * @throws IOException If the file is unreadable.
     */

    private static void verifyCheckpoint(NameLog log, Path file, String hub) throws IOException {
        try (NameLog checkpoint = new NameLog(hub, DirectoryConstants.getAdministrators(), null)) {
            checkpoint.restore(Files.readAllLines(file));

            long size = checkpoint.getSize();

            // A checkpoint may not claim more entries than replayed.
            Refusal.CHECKPOINT.unless(size == 0 || size <= log.getSize() && PlayerKeys.hash(log.getEntry(size)).equals(checkpoint.getHash()));
        }
    }

    /**
     * @param instant Entry or export time.
     * @return UTC month used in file names.
     */

    private static String getMonth(Instant instant) {
        return YearMonth.from(instant.atZone(ZoneOffset.UTC)).toString();
    }
}
