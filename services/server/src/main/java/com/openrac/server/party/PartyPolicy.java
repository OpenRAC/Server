package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Session;
import com.openrac.server.hub.HubController;
import com.openrac.server.chat.PlayerCard;
import com.openrac.identity.PlayerKeys;

import java.nio.BufferUnderflowException;
import java.util.HashSet;
import java.util.Set;

/** Immutable creator policy survives host election. Only ListingV2 can project its public fields. */
record PartyPolicy(int flags, int platforms, int inputs, Set<String> blocked, Set<String> allowed, Passwords password) {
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
        return new PartyPolicy(flags, platforms, inputs, blocked, allowed, new Passwords(secret));
    }

    boolean hidden() {
        return (flags & NetworkConstants.LIST_HIDDEN) != 0;
    }

    /**
     * @param session Creator or prospective member.
     * @return Whether the registration satisfies this room's optional trust requirement.
     */

    boolean admitsTrust(Session session) {
        return (flags & NetworkConstants.LIST_TRUSTED) == 0 || HubController.trusted(session.getAccountId());
    }

    boolean permits(Session session) {
        String key = session.getPlayerKey();
        return admitsTrust(session) && !blocked.contains(key) && (allowed.isEmpty() || allowed.contains(key));
    }

    boolean restrictsCard() {
        return platforms != NetworkConstants.PLATFORM_MASK || inputs != NetworkConstants.INPUT_MASK;
    }

    boolean matches(PlayerCard card) {
        if (!restrictsCard()) return true;
        return card != null && (platforms & 1 << card.platform()) != 0 && (inputs & 1 << card.input()) != 0;
    }
}
