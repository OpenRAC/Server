package com.openrac.hub.social;

import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.InboxMessage;
import com.openrac.hub.social.model.InvitationKind;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A single pending invitation of each kind per sender. Expiry uses the hub's time. Part of the
 * stored home.
 */

final class Inbox {
    private final Map<String, InboxMessage> items = new LinkedHashMap<>(); // Keyed by kind and sender.

    /**
     * Delivers an invitation.
     * @param kind What it invites to.
     * @param command The signed command.
     * @param text What the player sees.
     * @param now Epoch second.
     * @param expires When it is forgotten.
     */

    void deliver(InvitationKind kind, SocialCommand command, String text, long now, long expires) {
        removeExpired(now);
        String key = kind.getKey(command.root());

        Refusal.QUOTA.unless(!items.containsKey(key) && items.size() < SocialConstants.MAX_INVITATIONS);
        Refusal.EXPIRED.unless(now < expires && expires <= now + kind.getLifetime());
        items.put(key, new InboxMessage(command.root(), kind, command.signed(), text, expires));
    }

    /**
     * Takes an item out, for an answer.
     * @param id The item's number.
     * @param now Epoch second.
     * @return The item.
     */

    InboxMessage take(String id, long now) {
        removeExpired(now);
        InboxMessage message = items.values().stream().filter(item -> item.getId().equals(id)).findFirst().orElseThrow(Refusal.EXPIRED::create);

        items.remove(message.kind().getKey(message.from()));

        return message;
    }

    /**
     * @param now Epoch second.
     */

    void removeExpired(long now) {
        items.values().removeIf(item -> item.expires() <= now);
    }

    /**
     * @param root A sender none of whose items may stay.
     */

    void removeAll(String root) {
        items.values().removeIf(item -> item.from().equals(root));
    }

    /**
     * @param kind What it invited to.
     * @param root The sender.
     */

    void remove(InvitationKind kind, String root) {
        items.remove(kind.getKey(root));
    }

    /**
     * @param kind What it invites to.
     * @param root The sender.
     * @return The item, or null.
     */

    InboxMessage get(InvitationKind kind, String root) {
        return items.get(kind.getKey(root));
    }

    /**
     * @return Every item, oldest first, expired ones included.
     */

    List<InboxMessage> getAll() {
        return List.copyOf(items.values());
    }

    /**
     * @param root A sender.
     * @return Whether anything came from it.
     */

    boolean isFrom(String root) {
        return items.values().stream().anyMatch(item -> item.from().equals(root));
    }
}
