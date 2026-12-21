package com.openrac.hub.home;

import com.openrac.identity.PlayerKeys;

import java.util.LinkedHashMap;
import java.util.Map;

/** A single pending invitation of each kind per sender. Expiry uses authority time. */
public final class Inbox {
    static final int LIMIT = 16;
    final Map<String, Message> items = new LinkedHashMap<>();

    /** One signed item retained until dismissal, revocation or expiry. */

    record Message(String from, String kind, String signed, String text, long expires) {
        String id() {
            return PlayerKeys.hash(signed);
        }
    }

    void expire(long now) {
        items.values().removeIf(item -> item.expires <= now);
    }

    void remove(String root) {
        items.values().removeIf(item -> item.from.equals(root));
    }

    void send(ProfileStore.Command command, String text, long now, long expires) {
        expire(now);
        String key = command.action() + command.root();
        ProfileStore.require(!items.containsKey(key) && items.size() < LIMIT, "quota");
        long max = command.action().equals("join") ? 600 : 7 * 86400;
        ProfileStore.require(now < expires && expires <= now + max, "expired");
        items.put(key, new Message(command.root(), command.action(), command.signed(), text, expires));
    }

    Message take(String id, long now) {
        expire(now);
        Message item = items.values().stream().filter(m -> m.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("expired"));
        items.remove(item.kind + item.from);
        return item;
    }
}
