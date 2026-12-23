package com.openrac.hub.home;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/** Friends see a two-minute lease. Going invisible clears even the last seen time. */
public final class Presence {
    /** Only an opted-in server address can carry a join flag. */
    record Activity(long seen, String text, String server, boolean joinable, int platform, int input, String label) {}

    /** Polls renew basic presence. Only a pulse renews the join address. */
    private record Lease(long seen, Activity activity) {}

    private final Map<String, Lease> seen = new HashMap<>();

    void poll(String root, boolean visible, long now) {
        if (!visible) {
            seen.remove(root);
            return;
        }
        Lease last = seen.get(root);
        seen.put(root, new Lease(now, fresh(last, now) ? last.activity : null));
    }

    private static String decode(String field, int limit) {
        ProfileStore.require(field.length() <= limit * 2 && field.matches("([a-f0-9]{2})*"), "invalid");
        String value = new String(HexFormat.of().parseHex(field), StandardCharsets.US_ASCII);
        ProfileStore.require(value.matches("[ -~]*"), "invalid");
        return value;
    }

    void pulse(String root, boolean visible, long now, String value) {
        String[] fields = value.split(",", -1);
        ProfileStore.require(fields.length == 7 && fields[0].matches("[a-f0-9]{32}") && fields[3].matches("[01]")
                && fields[4].matches("-1|[0-4]") && fields[5].matches("-1|[0-5]"), "invalid");
        String text = decode(fields[1], 40);
        String server = decode(fields[2], 256);
        if (!server.isEmpty()) ProfileStore.validateEndpoint(server);
        boolean joinable = fields[3].equals("1");
        int platform = Integer.parseInt(fields[4]);
        int input = Integer.parseInt(fields[5]);
        String label = decode(fields[6], 16);
        ProfileStore.require(!text.isBlank() && (!joinable || !server.isEmpty()) && (platform < 0) == (input < 0)
                && (platform == 4 ? !label.isBlank() : label.isEmpty()), "invalid");
        if (visible) seen.put(root, new Lease(now, new Activity(now, text, server, joinable, platform, input, label)));
        else seen.remove(root);
    }

    boolean online(String root, long now) {
        Lease last = seen.get(root);
        return last != null && last.seen <= now && now - last.seen < 120;
    }

    private static boolean fresh(Lease last, long now) {
        return last != null && last.activity != null && last.activity.seen <= now && now - last.activity.seen < 120;
    }

    static Activity offline() {
        return new Activity(0, "Offline", "", false, -1, -1, "");
    }

    Activity get(String root, long now) {
        Lease last = seen.get(root);
        if (fresh(last, now)) return last.activity;
        if (online(root, now)) return new Activity(last.seen, "Online", "", false, -1, -1, "");
        return new Activity(last == null || last.seen > now ? 0 : last.seen, "Offline", "", false, -1, -1, "");
    }
}
