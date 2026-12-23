package com.openrac.server.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.session.Session;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Logs older clients in, which bring the token of their session at the hub. Only the hub knows
 * whose token it is.
 */

public final class TokenController {
    // Players waiting on the hub's answer to their token, by request.
    private static final Map<Integer, Session> waiting = new ConcurrentHashMap<>();
    private static final AtomicInteger nextRequest = new AtomicInteger(1);

    private TokenController() {}

    /**
     * Asks the hub whose session a player's token is. The player is told once the hub answers.
     * @param session The player that gave the token.
     * @param token The token from its hub login.
     */

    public static void verify(Session session, String token) {
        Channel link = HubController.getLink();

        // Without the hub nobody can vouch for the token.
        if (link == null) {
            session.send(new ErrorPacket(Opcodes.Error.TRY_LATER));
            return;
        }

        int request = nextRequest.getAndIncrement();

        waiting.put(request, session);
        link.writeAndFlush(new HubPacket(request, token));
    }

    /**
     * Tells the player the hub's answer to its token.
     * @param request The request the hub answers.
     * @param accountId The account the token belongs to, 0 when it is no session.
     * @param name The account's name.
     */

    public static void complete(int request, long accountId, String name) {
        Session session = waiting.remove(request);

        // The player left while the hub answered.
        if (session == null) return;

        // Account id 0 means the token is no session.
        if (accountId == 0) {
            session.send(new ErrorPacket(Opcodes.Error.SESSION_INVALID));
            return;
        }

        // A delayed legacy token cannot replace an authenticated key.
        if (!session.getPlayerKey().isEmpty() || session.getAccountId() != 0 || session.getParty() != null) return;

        // The hub knows the account, but this region turned it away.
        if (RegionController.getPolicy().limits(accountId, "", session.getInstallId(), session.getChannel().remoteAddress()).banned()) {
            session.close();
            return;
        }

        session.identify(name, "", session.getInstallId(), accountId);
        session.send(new AccountPacket(accountId, name, "", false));

        Log.info("Session " + session.getId() + " is account " + accountId + " (" + name + ").");
    }

    /**
     * Answers every waiting player once the link is gone.
     */

    static void failAll() {
        for (Session session : waiting.values()) session.send(new ErrorPacket(Opcodes.Error.TRY_LATER));

        waiting.clear();
    }
}
