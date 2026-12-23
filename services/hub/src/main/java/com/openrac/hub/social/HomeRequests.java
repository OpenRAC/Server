package com.openrac.hub.social;

import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Friendship;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;

import java.util.function.Supplier;

/**
 * Answers what a device signs for its own home: reads that carry the time, and changes that carry
 * the next revision.
 */

final class HomeRequests {
    private static final String TOKEN_PATTERN = "[0-9a-f]{32}"; // Makes every signed read unique.

    private final HomeStore store;
    private final Presence presence;
    private final SocialLimits limits;
    private final HomeViews views;
    private final Friendships friendships;
    private final HomeCommands commands;
    private final Supplier<HomeTransaction> transactions;

    /**
     * @param store The homes.
     * @param presence Who is online.
     * @param limits The write budgets.
     * @param views Writes the replies.
     * @param friendships The friendships.
     * @param commands Applies the changes.
     * @param transactions Starts a transaction.
     */

    HomeRequests(HomeStore store, Presence presence, SocialLimits limits, HomeViews views, Friendships friendships, HomeCommands commands,
                 Supplier<HomeTransaction> transactions) {
        this.store = store;
        this.presence = presence;
        this.limits = limits;
        this.views = views;
        this.friendships = friendships;
        this.commands = commands;
        this.transactions = transactions;
    }

    /**
     * Answers a verified command.
     * @param command The command.
     * @param account The player's identity.
     * @param now Epoch second.
     * @return The reply.
     */

    String handle(SocialCommand command, Profile account, long now) {
        Refusal.OWNER.unless(account.devices().contains(command.author()));
        HomeState state = store.getOrEmpty(command.root());

        return switch (command.action()) {
            case RECEIPT -> {
                limits.takeWrite(command.root(), now);
                yield RankingRequests.handle(command, account.id(), now);
            }
            case RANK -> RankingRequests.handle(command, account.id(), now);
            case PULSE -> pulse(command, state, now);
            case PROOF -> getProof(command, state, now);
            case DETAILS -> {
                Refusal.EXPIRED.unless(command.isRecent(now));
                Refusal.INVALID.unless(command.value().matches(TOKEN_PATTERN));
                yield views.createDetails(command.root(), account, state, now);
            }
            case POLL, READ, FETCH -> read(command, state, now);
            default -> change(command, account, state, now);
        };
    }

    /**
     * @param command The signed activity.
     * @param state The player's home.
     * @param now Epoch second.
     * @return The player's view.
     */

    private String pulse(SocialCommand command, HomeState state, long now) {
        Refusal.EXPIRED.unless(command.isRecent(now));
        limits.takeWrite(command.root(), now);
        presence.pulse(command.root(), state.isVisible(), now, command.value());

        return views.createView(state, now);
    }

    /**
     * @param command The signed request, naming a friend.
     * @param state The player's home.
     * @param now Epoch second.
     * @return Both decisions with the certificates behind them.
     */

    private String getProof(SocialCommand command, HomeState state, long now) {
        Refusal.EXPIRED.unless(command.isRecent(now));
        Friendship friendship = state.getFriends().get(command.value());

        Refusal.MISSING.unless(friendship != null && friendship.isPortable());

        return SocialJson.write(new Friendship(friendship.since(), friendship.invite(), friendship.accept(),
                friendships.getCertificate(friendship.inviter(), friendship.invite()),
                friendships.getCertificate(friendship.recipient(), friendship.accept())));
    }

    /**
     * @param command A poll, a read or a fetch.
     * @param state The player's home.
     * @param now Epoch second.
     * @return The view, or the address book.
     */

    private String read(SocialCommand command, HomeState state, long now) {
        Refusal.EXPIRED.unless(command.isRecent(now) && command.value().matches(TOKEN_PATTERN));

        // The address book is too long to go along every time.
        if (command.action() == SocialAction.FETCH) return SocialJson.write(state.getAddressBook());

        // A plain read, as from a second device, renews nothing.
        if (command.action() == SocialAction.POLL) presence.poll(command.root(), state.isVisible(), now);

        return views.createView(state, now);
    }

    /**
     * Applies and stores a change.
     * @param command The signed change.
     * @param account The player's identity.
     * @param state The player's home.
     * @param now Epoch second.
     * @return The player's new view.
     */

    private String change(SocialCommand command, Profile account, HomeState state, long now) {
        // The launcher repeats this one with every start.
        boolean logged = command.action() != SocialAction.VISIBLE;

        limits.takeWrite(command.root(), now);

        // Another device changed the home first.
        if (command.version() != state.getRevision() + 1) {
            if (logged) Log.debug("home stale account=" + account.id() + " revision=" + state.getRevision());

            throw Refusal.STALE.create();
        }

        HomeTransaction transaction = transactions.get();
        HomeState own = transaction.edit(command.root());

        commands.apply(command, account, own, transaction, now);
        transaction.commit();

        // Going invisible takes effect at once.
        if (!own.isVisible()) presence.clear(command.root());
        if (logged) Log.debug("home commit action=" + command.action().getCode() + " account=" + account.id() + " revision=" + own.getRevision());

        return views.createView(own, now);
    }
}
