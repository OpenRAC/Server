package com.openrac.server.party;

import com.openrac.identity.PlayerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Session;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.hub.HubController;
import com.openrac.server.moderation.ModerationStore;

import java.nio.BufferUnderflowException;
import java.util.HashSet;
import java.util.Set;

/** Immutable creator policy survives host election. Only ListingV2 can project its public fields. */

record PartyPolicy(int flags, int platforms, int inputs, Set<String> blocked, Set<String> allowed, Passwords password,
                   int maxPing, int voice, boolean removeIdle) {
    PartyPolicy(int flags, int platforms, int inputs, Set<String> blocked, Set<String> allowed, Passwords password) {
        this(flags, platforms, inputs, blocked, allowed, password, 0, (flags & NetworkConstants.LIST_VOICE) == 0 ? 0 : 1, false);
    }

    static final PartyPolicy OPEN = new PartyPolicy(0, NetworkConstants.PLATFORM_MASK, NetworkConstants.INPUT_MASK, Set.of(), Set.of(), null);

    static PartyPolicy read(InputBuffer in) {
        int flags = in.readUnsignedByte();
        int platforms = in.readUnsignedByte();
        int inputs = in.readUnsignedByte();
        // Seat counts and password state come from the server.
        if ((flags & ~(NetworkConstants.LIST_HIDDEN | NetworkConstants.LIST_VOICE | NetworkConstants.LIST_TRUSTED)) != 0
                || platforms == 0 || platforms > NetworkConstants.PLATFORM_MASK || inputs == 0 || inputs > NetworkConstants.INPUT_MASK)
            throw new BufferUnderflowException();
        return new PartyPolicy(flags, platforms, inputs, keys(in), keys(in), null);
    }

    PartyPolicy extended(InputBuffer in) {
        int limit = in.readUnsignedShort();
        int mode = in.readUnsignedByte();
        int idle = in.readUnsignedByte();
        if (limit > 2000 || mode > 2 || (mode == 0) != (voice == 0) || idle > 1) throw new BufferUnderflowException();
        return new PartyPolicy(flags, platforms, inputs, blocked, allowed, password, limit, mode, idle == 1);
    }

    /** A host limit uses the same round trip sum as the browser. No sample means try again. */
    int denial(Session guest, Session host, long now) {
        if (!admitsTrust(guest)) return 1;
        PlayerCard card = guest.card();
        if (platforms != NetworkConstants.PLATFORM_MASK && (card == null || (platforms & 1 << card.platform()) == 0)) return 2;
        if (inputs != NetworkConstants.INPUT_MASK && (card == null || (inputs & 1 << card.input()) == 0)) return 3;
        if (maxPing == 0 || guest == host) return 0;
        int a = guest.latency.sample(now);
        int b = host.latency.sample(now);
        if (a < 0 || b < 0) return 4;
        return a + b > maxPing ? 5 : 0;
    }

    private static Set<String> keys(InputBuffer in) {
        int count = in.readUnsignedByte();
        if (count > NetworkConstants.MAX_POLICY_KEYS) throw new BufferUnderflowException();
        Set<String> keys = new HashSet<>();
        while (count-- > 0) {
            String key = in.readStrictString(64);
            if (!PlayerKeys.valid(key) || !keys.add(key)) throw new BufferUnderflowException();
        }
        return Set.copyOf(keys);
    }

    PartyPolicy lock(String secret) {
        return new PartyPolicy(flags, platforms, inputs, blocked, allowed, new Passwords(secret), maxPing, voice, removeIdle);
    }

    boolean hidden() {
        return (flags & NetworkConstants.LIST_HIDDEN) != 0;
    }

    /**
     * @param session Creator or prospective member.
     * @return Whether the registration satisfies this room's optional trust requirement.
     */

    boolean admitsTrust(Session session) {
        if ((flags & NetworkConstants.LIST_TRUSTED) == 0) return true;

        // A local review can restrict even a hub-trusted player.
        String key = session.getPlayerKey();
        ModerationStore store = ModerationStore.local;
        if (HubController.trusted(session.getAccountId())) return store.reviewAllows(key);

        return !HubController.requiresAudit() && store.trusted(key);
    }

    boolean permits(Session session) {
        // An unverified guest identifier can deny contact but cannot authorize a join.
        return !blocked.contains(session.getContactKey()) && (allowed.isEmpty() || allowed.contains(session.getPlayerKey()));
    }

    boolean restrictsCard() {
        return platforms != NetworkConstants.PLATFORM_MASK || inputs != NetworkConstants.INPUT_MASK;
    }

    boolean matches(PlayerCard card) {
        if (!restrictsCard()) return true;
        return card != null && (platforms & 1 << card.platform()) != 0 && (inputs & 1 << card.input()) != 0;
    }
}
