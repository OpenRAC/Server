package com.openrac.hub.social;

import com.openrac.common.net.packets.model.web.WebClan;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Clan;
import com.openrac.hub.social.model.InboxMessage;
import com.openrac.hub.social.model.InvitationKind;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * What a signed-in browser may see and change of a player's home. The website has no device key, so
 * its changes carry a ticket where a signature would be.
 */

final class WebsiteHomes {
    static final String TICKET = "web:"; // Marks a decision without a portable signature.

    private final HomeStore store;
    private final NameLog log;
    private final SocialLimits limits;
    private final Clans clans;
    private final HomeCommands commands;
    private final HomeIdentities identities;
    private final Supplier<HomeTransaction> transactions;

    /**
     * @param homes The homes and everything that acts on them.
     */

    WebsiteHomes(SocialHomes homes) {
        store = homes.getStore();
        log = homes.getLog();
        limits = homes.getLimits();
        clans = homes.getClans();
        commands = homes.getCommands();
        identities = homes.getIdentities();
        transactions = homes::createTransaction;
    }

    /**
     * Runs one operation.
     * @param request The operation and the account the website checked.
     * @param now Epoch second.
     * @return The player's private view, public clans, or the outcome.
     */

    WebReply handle(WebRequest request, long now) {
        // Only public clan rosters can be read without a player.
        if (request.operation() == WebOperation.CLANS)
            return new WebReply("ok", 0, List.of(), Map.of(), List.of(), store.getClanHomes().stream().map(this::createClan).toList());

        Profile account = log.find(request.account());

        identities.reconcile(account.root());

        // A read must not advance the home's revision.
        if (request.operation() == WebOperation.HOME) return createHome(account, store.getOrEmpty(account.root()), now);

        limits.takeWebsiteWrite(account.root(), request.value(), now);
        change(request, account, now);

        return new WebReply("ok", account.id());
    }

    /**
     * Applies and stores a change.
     * @param request The operation and the other account.
     * @param account The player's identity.
     * @param now Epoch second.
     */

    private void change(WebRequest request, Profile account, long now) {
        HomeTransaction transaction = transactions.get();
        HomeState own = transaction.edit(account.root());

        // Leaving has no peer and uses normal succession.
        if (request.operation() == WebOperation.LEAVE) {
            Refusal.MISSING.unless(own.getClan() != null);
            clans.remove(transaction, account.root(), own.getClan());
        } else commands.apply(createCommand(request, account.root(), own, now), account, own, transaction, now);

        transaction.commit();
    }

    /**
     * @param request The operation and the other account.
     * @param root The player.
     * @param own The player's home.
     * @param now Epoch second.
     * @return The command a launcher would have signed.
     */

    private SocialCommand createCommand(WebRequest request, String root, HomeState own, long now) {
        String peer = log.find(request.peer()).root();

        Refusal.OWNER.unless(!root.equals(peer));

        return switch (request.operation()) {
            case REMOVE -> createCommand(root, own, SocialAction.REVOKE, peer);
            // It waits as long as one from the game.
            case INVITE -> createCommand(root, own, SocialAction.INVITE, peer + "," + (now + SocialConstants.INVITATION_SECONDS));
            case ACCEPT -> {
                InboxMessage message = own.getInbox().get(InvitationKind.FRIEND, peer);

                Refusal.MISSING.unless(message != null);
                yield createCommand(root, own, SocialAction.ACCEPT, message.getId());
            }
            case UNBLOCK -> createCommand(root, own, SocialAction.UNBLOCK, peer);
            default -> throw Refusal.INVALID.create();
        };
    }

    /**
     * @param root The player.
     * @param own The player's home.
     * @param action What to do.
     * @param value The action's argument.
     * @return The command, without a device.
     */

    private static SocialCommand createCommand(String root, HomeState own, SocialAction action, String value) {
        return new SocialCommand(root, "", action, own.getRevision() + 1, value, TICKET + UUID.randomUUID());
    }

    /**
     * @param account The player's identity.
     * @param state The player's home.
     * @param now Epoch second.
     * @return Its devices, contacts, blocks and clan.
     */

    private WebReply createHome(Profile account, HomeState state, long now) {
        Map<Long, String> contacts = new LinkedHashMap<>();
        List<Long> blocks = state.getBlocks().stream().map(log::getProfile).filter(Objects::nonNull).map(Profile::id).filter(id -> id > 0).toList();
        List<WebClan> clan = state.getClan() == null ? List.of() : List.of(createClan(state));

        state.getFriends().keySet().forEach(peer -> addContact(contacts, peer, "accepted"));
        state.getOutgoing().forEach((peer, expires) -> {
            // Expired requests no longer authorize acceptance.
            if (expires > now) addContact(contacts, peer, "outgoing");
        });
        state.getInbox().getAll().stream().filter(message -> message.kind() == InvitationKind.FRIEND && message.expires() > now)
                .forEach(message -> addContact(contacts, message.from(), "incoming"));

        return new WebReply("ok", account.id(), List.copyOf(account.devices()), contacts, blocks, clan);
    }

    /**
     * Omits unclaimed and remote identities, which have no player number.
     * @param contacts The list to add to.
     * @param root The other player.
     * @param status How they are connected.
     */

    private void addContact(Map<Long, String> contacts, String root, String status) {
        Profile player = log.getProfile(root);

        // A portable proof need not have a local profile.
        if (player != null && player.id() > 0 && !player.deleted()) contacts.put(player.id(), status);
    }

    /**
     * Keeps inboxes, leader keys and notices out of public clan data.
     * @param state A member's home.
     * @return Its clan.
     */

    private WebClan createClan(HomeState state) {
        Clan clan = state.getClan();

        return new WebClan(clan.id(), clan.name(), state.getTag(), clan.members().stream().map(root -> log.find(root).id()).toList());
    }
}
