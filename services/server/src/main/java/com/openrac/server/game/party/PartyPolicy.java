package com.openrac.server.game.party;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.values.Denial;
import com.openrac.common.net.packets.values.VoicePolicy;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.controllers.HubController;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.moderation.TrustLedger;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.hub.HubTrust;
import com.openrac.server.system.constants.PartyConstants;

import java.nio.BufferUnderflowException;
import java.util.HashSet;
import java.util.Set;

/**
 * Whom a party's creator lets in, and how. It never changes, so it outlives a change of host, and
 * only its public fields are ever listed.
 * @param flags Whether the party is hidden, has voice and takes trusted players only.
 * @param platforms A bit for each device allowed.
 * @param inputs A bit for each controller family allowed.
 * @param blocked The contact keys kept out.
 * @param allowed The player keys let in, empty for everybody.
 * @param password The party's lock, or null.
 * @param maxPing The longest round trip through the server, in milliseconds, or 0 for any.
 * @param voice What the creator allows on voice.
 * @param removesIdle Whether players who stand still are removed.
 */

public record PartyPolicy(int flags, int platforms, int inputs, Set<String> blocked, Set<String> allowed, Passwords password,
                          int maxPing, VoicePolicy voice, boolean removesIdle) {
    public static final PartyPolicy open = new PartyPolicy(0, RoomConstants.PLATFORM_MASK, RoomConstants.INPUT_MASK, Set.of(), Set.of(), null);

    /**
     * Creates a policy without the ping, voice and idle rules of newer clients.
     * @param flags Whether the party is hidden, has voice and takes trusted players only.
     * @param platforms A bit for each device allowed.
     * @param inputs A bit for each controller family allowed.
     * @param blocked The contact keys kept out.
     * @param allowed The player keys let in, empty for everybody.
     * @param password The party's lock, or null.
     */

    public PartyPolicy(int flags, int platforms, int inputs, Set<String> blocked, Set<String> allowed, Passwords password) {
        this(flags, platforms, inputs, blocked, allowed, password, 0,
                (flags & RoomConstants.LIST_VOICE) == 0 ? VoicePolicy.OFF : VoicePolicy.NORMAL, false);
    }

    /**
     * Reads the part of a policy every versioned client sends.
     * @param payload The rest of a CREATE2 request.
     * @return The policy, without a password.
     */

    public static PartyPolicy read(InputBuffer payload) {
        int flags = payload.readUnsignedByte();
        int platforms = payload.readUnsignedByte();
        int inputs = payload.readUnsignedByte();

        // An empty mask would keep everybody out, the host included.
        if ((flags & ~PartyConstants.CREATOR_FLAGS) != 0 || platforms == 0 || platforms > RoomConstants.PLATFORM_MASK
                || inputs == 0 || inputs > RoomConstants.INPUT_MASK) throw new BufferUnderflowException();

        return new PartyPolicy(flags, platforms, inputs, readKeys(payload), readKeys(payload), null);
    }

    /**
     * Reads a list of player keys.
     * @param payload The rest of the request.
     * @return The keys, each once.
     */

    private static Set<String> readKeys(InputBuffer payload) {
        int count = payload.readUnsignedByte();

        // More only comes from a broken client.
        if (count > RoomConstants.MAX_POLICY_KEYS) throw new BufferUnderflowException();

        Set<String> keys = new HashSet<>();

        for (int i = 0; i < count; i++) {
            String key = payload.readStrictString(PartyConstants.MAX_KEY_BYTES);

            // A malformed or repeated key only comes from a broken client.
            if (!PlayerKeys.isValid(key) || !keys.add(key)) throw new BufferUnderflowException();
        }

        return Set.copyOf(keys);
    }

    /**
     * Reads the rules newer clients add: the ping limit, the voice mode and the idle rule.
     * @param payload The rest of the request.
     * @return This policy with those rules.
     */

    public PartyPolicy readRules(InputBuffer payload) {
        int limit = payload.readUnsignedShort();
        VoicePolicy mode = VoicePolicy.get(payload.readUnsignedByte());
        int idle = payload.readUnsignedByte();

        // The voice mode has to agree with the voice flag.
        if (limit > PartyConstants.MAX_PING_LIMIT || mode == null || (mode == VoicePolicy.OFF) != (voice == VoicePolicy.OFF) || idle > 1)
            throw new BufferUnderflowException();

        return new PartyPolicy(flags, platforms, inputs, blocked, allowed, password, limit, mode, idle == 1);
    }

    /**
     * Puts a password on the policy, which takes long enough to stay off every shared thread.
     * @param secret The password.
     * @return This policy, locked.
     */

    public PartyPolicy lock(String secret) {
        return new PartyPolicy(flags, platforms, inputs, blocked, allowed, new Passwords(secret), maxPing, voice, removesIdle);
    }

    /**
     * @param session The creator or a player asking.
     * @return Whether its standing satisfies the party's optional trust rule.
     */

    public boolean admitsTrust(Session session) {
        // Most parties take anybody.
        if ((flags & RoomConstants.LIST_TRUSTED) == 0) return true;

        // A local review can restrict even a hub-trusted player.
        String key = session.getPlayerKey();
        TrustLedger store = ServerModeration.local.getTrust();

        // The hub's word counts unless this server looked into the player.
        if (HubTrust.isTrusted(session.getAccountId())) return store.isInGoodStanding(key);

        return !HubController.requiresAudit() && store.isTrusted(key);
    }

    /**
     * Checks a player against the creator's lists. An unverified guest's identifier can deny
     * contact but never authorizes a join.
     * @param session The player asking.
     * @return Whether neither list keeps it out.
     */

    public boolean permits(Session session) {
        return !blocked.contains(session.getContactKey()) && (allowed.isEmpty() || allowed.contains(session.getPlayerKey()));
    }

    /**
     * @param card A player's card, or null.
     * @return Whether its declared device and controller are both allowed.
     */

    public boolean allows(PlayerCard card) {
        return allowsPlatform(card) && allowsInput(card);
    }

    /**
     * @param card A player's card, or null.
     * @return Whether its device is allowed, which without a card only an open mask is.
     */

    private boolean allowsPlatform(PlayerCard card) {
        return platforms == RoomConstants.PLATFORM_MASK || card != null && (platforms & 1 << card.platform()) != 0;
    }

    /**
     * @param card A player's card, or null.
     * @return Whether its controller is allowed, which without a card only an open mask is.
     */

    private boolean allowsInput(PlayerCard card) {
        return inputs == RoomConstants.INPUT_MASK || card != null && (inputs & 1 << card.input()) != 0;
    }

    /**
     * @return Whether the policy reads a player's card at all.
     */

    public boolean restrictsCard() {
        return platforms != RoomConstants.PLATFORM_MASK || inputs != RoomConstants.INPUT_MASK;
    }

    /**
     * @return Whether the policy names any player, to keep out or to let in.
     */

    public boolean namesPlayers() {
        return !blocked.isEmpty() || !allowed.isEmpty();
    }

    /**
     * Checks a player against every rule but the guest lists. The ping limit covers the same two
     * round trips the game browser shows, and a missing sample means to try again.
     * @param guest The player asking.
     * @param host The party's host.
     * @param now The time, as Clock.now().
     * @return The first rule that keeps it out, or NONE.
     */

    Denial getDenial(Session guest, Session host, long now) {
        // Trust is not on the card.
        if (!admitsTrust(guest)) return Denial.TRUST;

        // The card is the player's own word on its device.
        if (!allowsPlatform(guest.getCard())) return Denial.PLATFORM;

        // And on the controller in its hands.
        if (!allowsInput(guest.getCard())) return Denial.INPUT;

        // A host has no ping to itself.
        if (maxPing == 0 || guest == host) return Denial.NONE;

        int near = guest.getLatency().getSample(now);
        int far = host.getLatency().getSample(now);

        // Either side may have gone unmeasured for a while.
        if (near < 0 || far < 0) return Denial.MEASURING;

        return near + far > maxPing ? Denial.PING : Denial.NONE;
    }

    /**
     * @return Whether lists and match finding skip the party.
     */

    public boolean isHidden() {
        return (flags & RoomConstants.LIST_HIDDEN) != 0;
    }
}
