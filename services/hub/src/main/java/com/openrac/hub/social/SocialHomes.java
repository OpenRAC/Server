package com.openrac.hub.social;

import com.openrac.common.database.social.FriendshipRow;
import com.openrac.common.database.social.HomeDao;
import com.openrac.common.net.packets.model.social.SocialReply;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.social.model.RecoveryMethod;

import java.util.List;
import java.util.function.LongSupplier;

/**
 * Every player's home at this hub: friends, blocks, clan, invitations and recovery settings. All
 * calls but block lookups and deliveries hold the homes' lock.
 */

public final class SocialHomes {
    private final NameLog log;
    private final ServerKey key;
    private final MirrorSettings settings;
    private final LongSupplier ticks;
    private final HomeStore store;
    private final SocialLimits limits = new SocialLimits();
    private final Presence presence = new Presence();
    private final Clans clans;
    private final Friendships friendships;
    private final HomeCommands commands;
    private final HomeIdentities identities;
    private final MirrorQueue mirrors;
    private final SocialRequests requests;
    private final WebsiteHomes website;
    private final SocialAdministration administration;

    /**
     * Loads every home and catches up with the identity journal.
     * @param key The hub's identity, which seals the homes and signs their mirrors.
     * @param log The verified identity journal.
     * @param homes The sealed rows.
     * @param settings Where this hub's homes live.
     * @param ticks A steady timer in milliseconds.
     */

    public SocialHomes(ServerKey key, NameLog log, HomeDao homes, MirrorSettings settings, LongSupplier ticks) {
        this.key = key;
        this.log = log;
        this.settings = settings;
        this.ticks = ticks;

        store = new HomeStore(new HomeVault(homes, key), new HomeQuota(log, settings.maxPlayers(), settings.localOnly()));
        clans = new Clans(store);
        friendships = new Friendships(store, log, clans);
        commands = new HomeCommands(store, log, settings, clans, friendships);
        identities = new HomeIdentities(store, log, clans, presence, this::createTransaction);
        mirrors = new MirrorQueue(store, log, key, settings);
        requests = new SocialRequests(this);
        website = new WebsiteHomes(this);
        administration = new SocialAdministration(this);

        /* The identity journal commits first. A crash between that and the home's
         * transaction must not leave an old policy or a live deleted row. */
        store.getRoots().forEach(identities::reconcile);
    }

    /**
     * Answers a launcher's or another hub's request.
     * @param request The request.
     * @param now Epoch second.
     * @param journal Takes a verified recovery decision.
     * @return The reply.
     */

    public String request(String request, long now, RecoveryJournal journal) {
        synchronized (store) {
            return requests.handle(request, now, journal);
        }
    }

    /**
     * Answers the website.
     * @param request The operation, already authenticated by the API.
     * @param now Epoch second.
     * @return Safe reply.
     */

    public WebReply web(WebRequest request, long now) {
        synchronized (store) {
            return website.handle(request, now);
        }
    }

    /**
     * Answers an operator.
     * @param request The operation, already authorized by the API.
     * @param now Epoch second.
     * @return Its page, or the outcome.
     */

    public SocialReply administer(SocialRequest request, long now) {
        synchronized (store) {
            return administration.handle(request, now);
        }
    }

    /**
     * Applies an identity change, only after the name journal has it.
     * @param account The identity after the change.
     * @param change The verified change.
     * @param method How a waiting recovery was authorized.
     */

    public void follow(Profile account, Change change, RecoveryMethod method) {
        synchronized (store) {
            identities.follow(account, change, method);
        }
    }

    /**
     * Completes an identity change this home missed.
     * @param root The identity.
     */

    public void reconcile(String root) {
        synchronized (store) {
            identities.reconcile(root);
        }
    }

    /**
     * Takes over confirmed friendships from the old password accounts, once each.
     * @param pairs Pairs whose accounts both hold a key.
     * @param now Epoch second.
     */

    public void importFriendships(List<FriendshipRow> pairs, long now) {
        synchronized (store) {
            friendships.importPairs(pairs, now, this::createTransaction);
        }
    }

    /**
     * Delivers the next changed homes to their mirrors. It never holds the lock while it waits.
     */

    public void replicate() {
        mirrors.deliver();
    }

    /**
     * @return A new transaction over the homes.
     */

    HomeTransaction createTransaction() {
        return new HomeTransaction(store, log, ticks);
    }

    /**
     * @param first An identity.
     * @param second Another identity.
     * @return Whether either blocks the other.
     */

    public boolean isBlocked(String first, String second) {
        return store.isBlocked(first, second);
    }

    /**
     * @return The write budgets, which identity changes share.
     */

    public SocialLimits getLimits() {
        return limits;
    }

    /**
     * @return The homes themselves.
     */

    HomeStore getStore() {
        return store;
    }

    /**
     * @return The directory's identities.
     */

    NameLog getLog() {
        return log;
    }

    /**
     * @return The hub's identity.
     */

    ServerKey getKey() {
        return key;
    }

    /**
     * @return Where this hub's homes live.
     */

    MirrorSettings getSettings() {
        return settings;
    }

    /**
     * @return Who is online.
     */

    Presence getPresence() {
        return presence;
    }

    /**
     * @return The clans.
     */

    Clans getClans() {
        return clans;
    }

    /**
     * @return The friendships.
     */

    Friendships getFriendships() {
        return friendships;
    }

    /**
     * @return What applies a signed command.
     */

    HomeCommands getCommands() {
        return commands;
    }

    /**
     * @return What makes the homes follow their identities.
     */

    HomeIdentities getIdentities() {
        return identities;
    }

    /**
     * @return The deliveries to other hubs.
     */

    MirrorQueue getMirrors() {
        return mirrors;
    }
}
