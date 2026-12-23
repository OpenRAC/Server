package com.openrac.server.worker;

import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.moderation.BanList;
import com.openrac.common.moderation.BanListFetcher;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.GameAdminController;
import com.openrac.server.database.moderation.BanListCache;
import com.openrac.server.database.moderation.ModerationRule;
import com.openrac.server.game.moderation.BanListSource;
import com.openrac.server.game.moderation.ReportSharing;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.moderation.SubjectKeys;
import com.openrac.server.system.constants.ModerationConstants;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Follows the ban lists of other operators that the settings pin, and puts their bans next to this
 * server's own.
 */

public final class BanListWorker implements AutoCloseable {
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    private final BanListCache cache = new BanListCache();

    private final List<BanListSource> sources = new ArrayList<>();
    private final Map<String, BanList> releases = new HashMap<>(); // The verified one per issuer.

    /**
     * Stops refreshing and withdraws the offer to share reports.
     */

    @Override
    public void close() {
        worker.shutdownNow();
        ReportSharing.clearRecipient();
    }

    /**
     * Loads the verified releases on disk, then refreshes them on a schedule.
     */

    public void start() {
        // Most servers follow nobody.
        if (ModerationConstants.BAN_LISTS.isEmpty()) return;

        for (String entry : ModerationConstants.BAN_LISTS.split(",")) addSource(BanListSource.parse(entry));

        install();
        worker.scheduleWithFixedDelay(this::refresh, 0, ModerationConstants.BAN_LIST_REFRESH_MINUTES, TimeUnit.MINUTES);
    }

    /**
     * Follows a list, with its last release until the first refresh.
     * @param source The list.
     */

    private void addSource(BanListSource source) {
        boolean known = sources.stream().anyMatch(other -> other.issuer().equals(source.issuer()));

        // Two keys for one name would fight over its bans.
        if (known || sources.size() >= ModerationConstants.MAX_BAN_LISTS) throw new IllegalArgumentException("Bad BAN_LISTS");

        BanList release = cache.load(source);

        sources.add(source);

        // A list saved earlier serves until the first fetch.
        if (release != null) releases.put(source.issuer(), release);
    }

    /**
     * Fetches every list, then applies what changed to the players online.
     */

    private void refresh() {
        try (BanListFetcher fetcher = new BanListFetcher()) {
            for (BanListSource source : sources) {
                try {
                    fetch(fetcher, source);
                } catch (IOException | IllegalArgumentException exception) {
                    // The release in use stays until it expires.
                    Log.warning("Rejected ban list update issuer=" + source.issuer());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }

            install();
            GameAdminController.refreshMembers();
        }
    }

    /**
     * Fetches a list's current release and keeps it when it is a valid successor.
     * @param fetcher The client.
     * @param source The list.
     * @throws IOException If it cannot be fetched or saved.
     * @throws InterruptedException If the server is stopping.
     */

    private void fetch(BanListFetcher fetcher, BanListSource source) throws IOException, InterruptedException {
        BanListFetcher.Response response = fetcher.fetch(new SubscriptionRow(source.issuer(), source.url(), source.key(), 1, 0, null, null, 0, 0, ""));

        // The list did not change, or its server is down.
        if (response.status() != HttpURLConnection.HTTP_OK) return;

        BanList release = source.verify(response.body(), releases.get(source.issuer()), System.currentTimeMillis() / 1000);

        cache.save(source, response.body());
        releases.put(source.issuer(), release);
    }

    /**
     * Puts the bans of every current release in force. The first list that takes reports gets them.
     */

    private void install() {
        long now = System.currentTimeMillis();
        List<ModerationRule> rules = new ArrayList<>();
        BanListSource recipient = null;

        for (BanListSource source : sources) {
            BanList release = releases.get(source.issuer());

            // Never fetched, not valid yet, or expired.
            if (release == null || release.issuedAt() * 1000 > now || release.expiresAt() * 1000 <= now) continue;

            // Reports go to the first list that takes them.
            if (recipient == null && !source.reports().isEmpty()) recipient = source;

            addRules(rules, source, release, now);
        }

        ServerModeration.local.getRules().setListRules(rules);

        // Players may only share reports with a list in force.
        if (recipient == null) ReportSharing.clearRecipient();
        else ReportSharing.setRecipient(recipient, releases.get(recipient.issuer()).expiresAt() * 1000);
    }

    /**
     * Adds the bans of a release that still apply.
     * @param rules The rules so far.
     * @param source The list.
     * @param release Its release.
     * @param now The time in UTC milliseconds.
     */

    private static void addRules(List<ModerationRule> rules, BanListSource source, BanList release, long now) {
        for (BanList.Entry entry : release.entries()) {
            long deadline = entry.getDeadline(release.expiresAt());

            // Revoked bans stay listed so older releases cannot return them.
            if (entry.revoked() || deadline <= now) continue;

            Action action = switch (entry.action()) {
                case BAN -> Action.KEY;
                case MUTE_CHAT -> Action.CHAT;
                case MUTE_VOICE -> Action.VOICE;
            };

            rules.add(new ModerationRule(0, action.ordinal(), SubjectKeys.ofKey(entry.account()), entry.account(), "", source.issuer(),
                    entry.reason(), deadline, entry.appeal()));
        }
    }
}
