package com.openrac.hub.home;

import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.PlayerKeys;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** The paper key can redirect friends without granting a name, a login or a recovery vote. */
final class Relocation {
    private Relocation() {}

    /** Public destination signed by the recovery key. */
    record Route(String root, long version, String hub, String device, String address) {}

    /** Public redirects and private status for confirmed contacts. */
    record Visit(Map<String, String> routes, Map<String, Presence.Activity> activity) {}

    static Route read(String text) {
        String[] f = text.split("\\|", -1);
        ProfileStore.require(f.length == 7 && f[0].equals("openrac-route-v1") && PlayerKeys.valid(f[1])
                && f[2].matches("[1-9][0-9]{0,16}") && PlayerKeys.valid(f[3]) && PlayerKeys.valid(f[4])
                && PlayerKeys.verify(f[1], text.substring(0, text.lastIndexOf('|')), f[6]), "owner");
        ProfileStore.validateEndpoint(f[5]);
        return new Route(f[1], Long.parseLong(f[2]), f[3], f[4], f[5]);
    }

    static String publish(String request, Map<String, String> mirrors, HomeStorage storage, java.util.function.Consumer<String> admit) {
        int split = request.indexOf('~');
        ProfileStore.require(split > 0 && request.length() <= 2048, "invalid");
        Change start = Change.read(request.substring(0, split));
        String text = request.substring(split + 1);
        Route route = read(text);
        // Require registration work before allocating a relay slot.
        ProfileStore.require(start.action().equals("start") && start.version() == 1 && start.root().equals(route.root)
                && start.author().equals(route.root) && PlayerKeys.valid(start.value()), "owner");
        admit.accept(route.root);
        String slot = "route/" + route.root;
        String old = mirrors.get(slot);
        if (!text.equals(old)) {
            ProfileStore.require(old == null || read(old).version < route.version, "stale");
            storage.save(Map.of(slot, text));
            mirrors.put(slot, text);
        }
        return route.root;
    }

    static String visit(ProfileStore.Command request, NameLog log, Map<String, ProfileStore.State> players,
                        Map<String, String> mirrors, Presence presence, long now) {
        ProfileStore.require(Math.abs(request.version() - now) <= 90, "expired");
        String[] keys = request.value().split(",", -1);
        ProfileStore.require(keys.length <= 32, "quota");
        Profile user = log.profile(request.root());
        Map<String, String> routes = new LinkedHashMap<>();
        Map<String, Presence.Activity> activity = new LinkedHashMap<>();
        for (String key : keys) {
            ProfileStore.require(PlayerKeys.valid(key), "invalid");
            String route = mirrors.get("route/" + key);
            if (route != null) routes.put(key, route);
            ProfileStore.State peer = players.get(key);
            if (peer == null || peer.blocks.contains(request.root())) continue;
            ProfileStore.Pair pair = peer.friends.get(request.root());
            if (pair == null || pair.invite().isEmpty()) continue;
            // Unknown visitors must hold the key that signed this pair.
            if (user == null) {
                String[] sent = pair.invite().split("\\|", -1);
                String[] accepted = pair.accept().split("\\|", -1);
                String author = sent[1].equals(request.root()) ? sent[2] : accepted[2];
                if (!author.equals(request.author())) continue;
            } else if (user.deleted() || !user.devices().contains(request.author())) continue;
            activity.put(key, presence.get(key, now));
        }
        return ProfileStore.json.toJson(new Visit(routes, activity));
    }

    private static ProfileStore.Command signed(String value, String path, String hub, String action) {
        ProfileStore.require(value.length() <= 4096 && path.length() <= 7168, "quota");
        ProfileStore.Command command = ProfileStore.Command.parse(value, value.split("\\|", -1));
        ProfileStore.require(command.action().equals(action) && command.version() > 0
                && NameLog.delegated(path, hub, command.root(), command.author()), "owner");
        return command;
    }

    static void restore(ProfileStore.Command request, ProfileStore.State own, long now) {
        ProfileStore.require(request.value().length() <= 24000, "quota");
        String[] fields = new String(Base64.getDecoder().decode(request.value()), StandardCharsets.US_ASCII).split("\n", -1);
        ProfileStore.require(fields.length == 6 && PlayerKeys.valid(fields[0]) && fields[1].matches("[0-9]{1,12}"), "invalid");
        long since = Long.parseLong(fields[1]);
        ProfileStore.Command sent = signed(fields[2], fields[4], fields[0], "invite");
        ProfileStore.Command accepted = signed(fields[3], fields[5], fields[0], "accept");
        String[] target = sent.value().split(",", -1);
        ProfileStore.require(target.length == 2 && target[0].equals(accepted.root()) && target[1].matches("[0-9]{1,12}")
                && !sent.root().equals(accepted.root()) && accepted.value().equals(PlayerKeys.hash(sent.signed()))
                && (request.root().equals(sent.root()) || request.root().equals(accepted.root())), "owner");
        long until = Long.parseLong(target[1]);
        ProfileStore.require(since > 0 && since <= now && since < until && until - since <= 604800, "expired");
        String peer = sent.root().equals(request.root()) ? accepted.root() : sent.root();
        ProfileStore.require(own.friends.size() < 32 && !own.blocks.contains(peer) && !own.friends.containsKey(peer), "quota");
        // Only this owner's address book changes. The peer grants access separately.
        own.friends.put(peer, new ProfileStore.Pair(since, fields[2], fields[3], fields[4], fields[5]));
        own.carried.put(peer, fields[0]);
    }
}
