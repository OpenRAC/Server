package com.openrac.server.chat;

import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.net.NetworkConstants;
import com.openrac.net.limits.RateLimit;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Session;
import com.openrac.server.net.VoiceRouter;
import com.openrac.server.party.AdmissionPolicy;

import java.nio.BufferUnderflowException;
import java.util.HashSet;
import java.util.Set;

/** Per-session lobby preferences survive a party and a token rebind. */
public final class Social {
    public final RateLimit invites = new RateLimit(3, 1.0 / 20);
    final RateLimit probes = new RateLimit(1, 0.4);
    long echo;
    int host;
    final RateLimit changes = new RateLimit(2, 0.5);
    public volatile VoiceRouter voice;
    int last;
    private volatile Set<Long> blocked = Set.of();

    /** @return Whether this client can receive named rooms and whispers. */
    public boolean rooms(Session session) {
        return (session.extensions() & NetworkConstants.EXT_ROOMS) != 0;
    }

    /** @return Game offer flags common to an initial login and a rebind. */
    public int offer(Session session) {
        if (!rooms(session)) return 0;
        int flags = NetworkConstants.OFFER_ROOMS;
        if ((session.extensions() & NetworkConstants.EXT_INVITES) != 0) flags |= NetworkConstants.OFFER_INVITES;
        if (session.resumes() && AdmissionPolicy.secure(session)) flags |= NetworkConstants.OFFER_RECONNECT;
        return flags;
    }

    /** Negative entries name guest sessions. Positive entries are verified accounts. */
    void replace(InputBuffer in) {
        int count = in.readUnsignedByte();
        if (count > 128 || in.size() != count * Long.BYTES) throw new BufferUnderflowException();
        Set<Long> next = new HashSet<>();
        while (count-- > 0) {
            long id = in.readLong();
            if (id == 0 || id < -Integer.MAX_VALUE || !next.add(id)) throw new BufferUnderflowException();
        }
        blocked = Set.copyOf(next);
    }

    private boolean blocks(int session, long account) {
        return blocked.contains(account) || blocked.contains(-(long)session);
    }

    /** @return Whether either player has blocked contact. */
    public static boolean blocked(Session a, Session b) {
        return a.social.blocks(b.getId(), b.getAccountId()) || b.social.blocks(a.getId(), a.getAccountId())
                || blocked(a.getContactKey(), b.getContactKey());
    }

    static boolean blocked(String first, String second) {
        Directory directory = AccountController.directory();
        return directory != null && directory.blocked(first, second);
    }

    /** @return A snapshot for filtering recent lines even after the sender leaves. */
    Set<Long> blocks() {
        return blocked;
    }
}
