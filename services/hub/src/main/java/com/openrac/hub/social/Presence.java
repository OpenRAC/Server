package com.openrac.hub.social;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Activity;
import com.openrac.hub.social.model.HomeEndpoint;
import com.openrac.hub.system.constants.SocialConstants;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Friends see a two-minute lease. Going invisible clears even the last seen time.
 */

final class Presence {
    private static final String TOKEN_PATTERN = "[a-f0-9]{32}"; // Makes every signed pulse unique.

    private final Map<String, Lease> leases = new HashMap<>();

    /**
     * Renews basic presence. An activity keeps its own, older lease.
     * @param root The player.
     * @param visible Whether friends may see it.
     * @param now Epoch second.
     */

    void poll(String root, boolean visible, long now) {
        // An invisible player leaves no trace.
        if (!visible) {
            clear(root);
            return;
        }

        Lease last = leases.get(root);

        leases.put(root, new Lease(now, hasActivity(last, now) ? last.activity() : null));
    }

    /**
     * Publishes what a player is doing, and renews the address friends may join.
     * @param root The player.
     * @param visible Whether friends may see it.
     * @param now Epoch second.
     * @param value The signed activity.
     */

    void pulse(String root, boolean visible, long now, String value) {
        Activity activity = readActivity(value, now);

        // An invisible player's activity is checked all the same.
        if (visible) leases.put(root, new Lease(now, activity));
        else clear(root);
    }

    /**
     * @param root A player friends must no longer see.
     */

    void clear(String root) {
        leases.remove(root);
    }

    /**
     * @param value A token, the text and server in hex, a join flag, the platform, the input, a label in hex
     *              and, from launchers of more than one online game, the game.
     * @param now Epoch second.
     * @return The activity.
     */

    private static Activity readActivity(String value, long now) {
        String[] fields = value.split(",", -1);

        Refusal.INVALID.unless((fields.length == 7 || fields.length == 8 && OnlineGame.isKey(fields[7])) && fields[0].matches(TOKEN_PATTERN) && fields[3].matches("[01]")
                && fields[4].matches("-1|[0-4]") && fields[5].matches("-1|[0-5]"));
        String text = decode(fields[1], SocialConstants.MAX_ACTIVITY_LENGTH);
        String server = decode(fields[2], SocialConstants.MAX_ACTIVITY_SERVER_LENGTH);

        // Players may be in a game without telling where.
        if (!server.isEmpty()) HomeEndpoint.require(server);

        boolean joinable = fields[3].equals("1");
        int platform = Integer.parseInt(fields[4]);
        int input = Integer.parseInt(fields[5]);
        String label = decode(fields[6], SocialConstants.MAX_ACTIVITY_LABEL_LENGTH);

        // Only a custom platform names itself.
        boolean labelled = platform == SocialConstants.CUSTOM_PLATFORM ? !label.isBlank() : label.isEmpty();

        Refusal.INVALID.unless(!text.isBlank() && (!joinable || !server.isEmpty()) && (platform < 0) == (input < 0) && labelled);

        return new Activity(now, text, server, joinable, platform, input, label, fields.length == 8 ? fields[7] : "");
    }

    /**
     * @param field Text in hex.
     * @param limit The most characters.
     * @return The printable text.
     */

    private static String decode(String field, int limit) {
        Refusal.INVALID.unless(field.length() <= limit * 2 && field.matches("([a-f0-9]{2})*"));
        String text = new String(HexFormat.of().parseHex(field), StandardCharsets.US_ASCII);

        Refusal.INVALID.unless(text.matches("[ -~]*"));

        return text;
    }

    /**
     * @param root A player.
     * @param now Epoch second.
     * @return What its friends may see.
     */

    Activity get(String root, long now) {
        Lease last = leases.get(root);

        // The launcher's own words, while it keeps pulsing.
        if (hasActivity(last, now)) return last.activity();

        // A poll alone only says that somebody is there.
        if (isOnline(root, now)) return Activity.create(last.seen(), "Online");

        return Activity.create(last == null || last.seen() > now ? 0 : last.seen(), "Offline");
    }

    /**
     * @param root A player.
     * @param now Epoch second.
     * @return Whether its lease still runs.
     */

    boolean isOnline(String root, long now) {
        Lease last = leases.get(root);

        return last != null && isFresh(last.seen(), now);
    }

    /**
     * @param last A lease, or null.
     * @param now Epoch second.
     * @return Whether it carries an activity that still counts.
     */

    private static boolean hasActivity(Lease last, long now) {
        return last != null && last.activity() != null && isFresh(last.activity().seen(), now);
    }

    /**
     * @param seen When something was heard.
     * @param now Epoch second.
     * @return Whether that is recent. A clock set back makes it old.
     */

    private static boolean isFresh(long seen, long now) {
        return seen <= now && now - seen < SocialConstants.PRESENCE_SECONDS;
    }

    /**
     * Polls renew basic presence. Only a pulse renews the join address.
     * @param seen The last poll or pulse.
     * @param activity The last pulse's activity, or null.
     */

    private record Lease(long seen, Activity activity) {}
}
