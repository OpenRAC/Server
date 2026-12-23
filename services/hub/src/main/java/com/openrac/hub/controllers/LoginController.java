package com.openrac.hub.controllers;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.utils.Utils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers which account each connection logged in to. That account may write its own stats, and
 * loses the right once its key changes or a ban reaches it.
 */

public final class LoginController {
    private static final AttributeKey<AccountRow> accountKey = AttributeKey.valueOf("account");

    private static final Map<Channel, ServerMember> logins = new ConcurrentHashMap<>();
    private static final Map<Channel, Long> grants = new ConcurrentHashMap<>(); // The account whose stats a connection may write.

    private LoginController() {}

    /**
     * Logs a connection in.
     * @param channel The authenticated connection.
     * @param account The account entitled to submit stats.
     * @param root The verified public player key, or empty.
     */

    static void bind(Channel channel, AccountRow account, String root) {
        channel.attr(accountKey).set(account);
        grants.put(channel, account.id());
        logins.put(channel, new ServerMember(0, account.id(), account.name(), Utils.getAddress(channel.remoteAddress()), root, "", "", DiscRegion.UNKNOWN,
                "", "", System.currentTimeMillis(), 0, -1, -1, false, 0, 0, 0, 0, Map.of(), "UNKNOWN", 0, 0, 0, false));
        channel.closeFuture().addListener(ignored -> {
            grants.remove(channel);
            logins.remove(channel);
        });
    }

    /**
     * Takes the account off a connection that logs out or goes on as a guest.
     * @param channel The connection.
     */

    static void release(Channel channel) {
        channel.attr(accountKey).set(null);
    }

    /**
     * Takes an account off every connection it logged in on.
     * @param accountId The account whose old connections must lose stats access.
     */

    public static void invalidate(long accountId) {
        grants.forEach((channel, bound) -> {
            // Revocation applies to every device already logged in.
            if (bound == accountId && grants.remove(channel, bound)) release(channel);
        });
    }

    /**
     * Closes the connections a newly installed policy no longer admits.
     */

    static void enforcePolicy() {
        logins.forEach((channel, member) -> {
            // A newly issued ban must reach existing hub connections too.
            if (isBlocked(channel, member.account(), member.playerKey())) channel.close();
        });
    }

    /**
     * @param channel The connection, whose actual peer counts for address bans.
     * @param accountId The account.
     * @param root The player key, or empty.
     * @return Whether the policy keeps it out.
     */

    static boolean isBlocked(Channel channel, long accountId, String root) {
        ServerPolicy policy = PolicyController.getPolicy();

        return policy.settings().maintenance() || policy.limits(accountId, root, channel.remoteAddress()).banned();
    }

    /**
     * @param channel A client's connection to the hub.
     * @return The account it logged in to, or null.
     */

    public static AccountRow getAccount(Channel channel) {
        return channel.attr(accountKey).get();
    }

    /**
     * @return Current authenticated logins, excluding revoked grants.
     */

    static List<ServerMember> getLogins() {
        return logins.entrySet().stream().filter(login -> getAccount(login.getKey()) != null).map(Map.Entry::getValue).toList();
    }
}
