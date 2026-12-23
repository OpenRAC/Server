package com.openrac.server.moderation;

import com.openrac.hub.moderation.banlist.BanList;
import com.openrac.hub.moderation.banlist.ListFetcher;
import com.openrac.hub.moderation.banlist.SubscriptionStore.Subscription;
import com.openrac.identity.PlayerKeys;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** One independent set of pins per region. Neither players nor feeds can choose the HTTPS destinations. */

public final class Subscriptions implements AutoCloseable {
    /** A report destination and its release deadline. */
    private record Recipient(Source source, long expires) {}
    private static volatile Recipient share;
    private static final Semaphore pending = new Semaphore(8);
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    private final Path folder = Path.of(Environment.getString("MODERATION_DIR", "data/moderation"), "lists");
    private final List<Source> sources = new ArrayList<>();
    private final java.util.Map<String, BanList> active = new java.util.HashMap<>();

    /** A pinned source with an optional report endpoint. */
    record Source(String issuer, String key, String url, String reports) {
        Source {
            if (!BanList.validIssuer(issuer) || !PlayerKeys.valid(key) || !valid(url) || !reports.isEmpty() && !valid(reports))
                throw new IllegalArgumentException("Bad BAN_LISTS entry");
        }
        private static boolean valid(String value) {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPort() != 0 && uri.getPort() <= 65535;
        }
    }

    /**
     * Loads verified cached releases before the first scheduled refresh.
     */

    public void start() {
        String config = Environment.getString("BAN_LISTS", "");
        if (config.isEmpty()) return;
        for (String line : config.split(",")) {
            String[] fields = line.strip().split("[|]", -1);
            if (fields.length < 3 || fields.length > 4 || sources.size() >= 8
                    || sources.stream().anyMatch(s -> s.issuer.equals(fields[0]))) throw new IllegalArgumentException("Bad BAN_LISTS");
            Source source = new Source(fields[0], fields[1], fields[2], fields.length == 4 ? fields[3] : "");
            sources.add(source);
            Path file = file(source);
            try {
                if (Files.exists(file)) active.put(source.issuer, BanList.verify(Files.readString(file), source.issuer, source.key));
            } catch (IOException | IllegalArgumentException error) {
                throw new IllegalStateException("Cannot verify cached ban list " + source.issuer, error);
            }
        }
        install();
        worker.scheduleWithFixedDelay(this::refresh, 0, 15, TimeUnit.MINUTES);
    }

    private Path file(Source source) {
        return folder.resolve(source.issuer + "-" + source.key + ".json");
    }

    static BanList verify(Source source, String body, BanList previous, long now) {
        BanList list = BanList.verify(body, source.issuer, source.key);
        if (list.issuedAt() > now || list.expiresAt() <= now || previous != null && (previous.serial() > list.serial()
                || previous.serial() == list.serial() && !previous.equals(list))) throw new IllegalArgumentException();
        return list;
    }

    private void refresh() {
        try (ListFetcher fetcher = new ListFetcher()) {
            for (Source source : sources) {
                try {
                    ListFetcher.Response response = fetcher.fetch(new Subscription(source.issuer, source.url, source.key, 1, 0, null, null, 0, 0, ""));
                    if (response.status() != 200) continue;
                    BanList list = verify(source, response.body(), active.get(source.issuer), System.currentTimeMillis() / 1000);
                    Files.createDirectories(folder);
                    Path temp = Files.createTempFile(folder, "list", ".tmp");
                    Files.writeString(temp, response.body());
                    Files.move(temp, file(source), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    active.put(source.issuer, list);
                } catch (IOException | IllegalArgumentException error) {
                    Log.warning("Rejected ban list update issuer=" + source.issuer);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            install();
            GameAdmin.refresh();
        }
    }

    private void install() {
        long now = System.currentTimeMillis();
        List<ModerationStore.Rule> rules = new ArrayList<>();
        Recipient recipient = null;
        for (Source source : sources) {
            BanList list = active.get(source.issuer);
            if (list == null || list.issuedAt() * 1000 > now || list.expiresAt() * 1000 <= now) continue;
            if (recipient == null && !source.reports.isEmpty()) recipient = new Recipient(source, list.expiresAt() * 1000);
            for (BanList.Entry entry : list.entries()) {
                if (entry.revoked() || entry.deadline(list.expiresAt()) <= now) continue;
                int kind = switch (entry.action()) {
                    case BAN -> ModerationStore.KEY;
                    case MUTE_CHAT -> ModerationStore.CHAT;
                    case MUTE_VOICE -> ModerationStore.VOICE;
                };
                rules.add(new ModerationStore.Rule(0, kind, "k:" + entry.account(), entry.account(), "", source.issuer,
                        entry.reason(), entry.deadline(list.expiresAt()), entry.appeal()));
            }
        }
        ModerationStore.local.feeds(rules);
        share = recipient;
    }

    static Source destination(String issuer) {
        Recipient recipient = share;
        if (recipient == null || recipient.expires <= System.currentTimeMillis()) return null;
        return issuer == null || recipient.source.issuer.equals(issuer) ? recipient.source : null;
    }

    static String recipient() {
        Source source = destination(null);
        return source == null ? "" : source.issuer;
    }

    /** An explicit opt-in covers the note and selected evidence only. No IP or install id leaves the region. */

    static void forward(ModerationStore.Case report, Source source) {
        if (!report.share() || source == null || !pending.tryAcquire()) return;
        String subject = report.to().startsWith("k:") ? report.to().substring(2) : "";
        String body = ModerationStore.json.toJson(java.util.Map.of("issuer", source.issuer, "subject", subject,
                "reason", report.reason(), "note", report.note(), "time", report.time(), "chat", report.chat(), "states", report.states()));
        Thread.startVirtualThread(() -> {
            try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
                HttpRequest request = HttpRequest.newBuilder(URI.create(source.reports)).timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
                int status = client.send(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.discarding(), 4096)).statusCode();
                if (status < 200 || status >= 300) Log.warning("Report delivery refused issuer=" + source.issuer);
            } catch (IOException error) {
                Log.warning("Report delivery failed issuer=" + source.issuer);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } finally {
                pending.release();
            }
        });
    }

    /**
     * Stops refreshes and withdraws the report destination.
     */

    @Override
    public void close() {
        worker.shutdownNow();
        share = null;
    }
}
