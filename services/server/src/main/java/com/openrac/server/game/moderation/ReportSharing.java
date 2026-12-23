package com.openrac.server.game.moderation;

import com.google.gson.Gson;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.system.constants.ModerationConstants;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Semaphore;

/**
 * Sends a report to the operator of a ban list, when its author agreed to that. The settings alone
 * choose where it goes; neither players nor the lists can.
 */

public final class ReportSharing {
    private static final Semaphore slots = new Semaphore(ModerationConstants.MAX_FORWARDED_REPORTS);
    private static final Gson gson = new Gson();

    private static volatile Recipient recipient; // Null while no list takes reports.

    private ReportSharing() {}

    /**
     * Sends a report with the note and the selected evidence only. No address or install id leaves
     * the region.
     * @param report The report.
     * @param source The list whose operator gets it.
     */

    public static void forward(ReportCase report, BanListSource source) {
        // A slow operator must not collect waiting reports.
        if (!report.share() || source == null || !slots.tryAcquire()) return;

        String body = gson.toJson(Map.of("issuer", source.issuer(), "subject", SubjectKeys.readKey(report.to()), "reason", report.reason(),
                "note", report.note(), "time", report.time(), "chat", report.chat(), "states", report.states()));

        Thread.startVirtualThread(() -> {
            try {
                post(source, body);
            } finally {
                slots.release();
            }
        });
    }

    /**
     * Delivers a report, or logs why it could not.
     * @param source The list whose operator gets it.
     * @param body The report in JSON.
     */

    private static void post(BanListSource source, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(source.reports()))
                .timeout(Duration.ofSeconds(ModerationConstants.FORWARD_TIMEOUT_SECONDS))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        // Nobody reads the answer, so keep little of it.
        HttpResponse.BodyHandler<Void> discarded = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.discarding(),
                ModerationConstants.MAX_FORWARD_ANSWER_BYTES);

        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(ModerationConstants.FORWARD_CONNECT_SECONDS)).build()) {
            int status = client.send(request, discarded).statusCode();

            // Any success status will do.
            if (status < 200 || status >= 300) Log.warning("Report delivery refused issuer=" + source.issuer());
        } catch (IOException exception) {
            Log.warning("Report delivery failed issuer=" + source.issuer());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Finds where a player agreed to send its report.
     * @param issuer The list's name, as the player saw it.
     * @return The list, or null when it no longer takes reports.
     */

    public static BanListSource findRecipient(String issuer) {
        Recipient current = getCurrent();

        return current != null && current.source().issuer().equals(issuer) ? current.source() : null;
    }

    /**
     * @return The name of the list that takes reports, empty for none.
     */

    public static String getRecipientName() {
        Recipient current = getCurrent();

        return current == null ? "" : current.source().issuer();
    }

    /**
     * @return Who takes reports now, or null.
     */

    private static Recipient getCurrent() {
        Recipient current = recipient;

        // An expired list no longer speaks for its operator.
        return current == null || current.expires() <= System.currentTimeMillis() ? null : current;
    }

    /**
     * @param source The list whose operator takes reports.
     * @param expires When its release ends, in UTC milliseconds.
     */

    public static void setRecipient(BanListSource source, long expires) {
        recipient = new Recipient(source, expires);
    }

    /**
     * Stops offering to share reports.
     */

    public static void clearRecipient() {
        recipient = null;
    }

    /**
     * Who takes reports.
     * @param source The list it runs.
     * @param expires When the list's release ends, in UTC milliseconds.
     */

    private record Recipient(BanListSource source, long expires) {}
}
