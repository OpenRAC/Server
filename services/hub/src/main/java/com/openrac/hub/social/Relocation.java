package com.openrac.hub.social;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.ChangeAction;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Activity;
import com.openrac.hub.social.model.Friendship;
import com.openrac.hub.social.model.HomeEndpoint;
import com.openrac.hub.social.model.Route;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.social.model.Visit;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Moves a home between hubs. The paper key can redirect friends without granting a name, a login or
 * a recovery vote.
 */

final class Relocation {
    private final HomeStore store;
    private final NameLog log;
    private final Presence presence;
    private final ServerKey key;
    private final MirrorSettings settings;

    /**
     * @param store The homes and the redirects of those that left.
     * @param log The directory's identities.
     * @param presence Who is online.
     * @param key This hub's identity.
     * @param settings This hub's address.
     */

    Relocation(HomeStore store, NameLog log, Presence presence, ServerKey key, MirrorSettings settings) {
        this.store = store;
        this.log = log;
        this.presence = presence;
        this.key = key;
        this.settings = settings;
    }

    /**
     * Reads a signed redirect.
     * @param text The redirect.
     * @return The destination.
     */

    static Route readRoute(String text) {
        String[] fields = text.split("\\|", -1);

        Refusal.OWNER.unless(fields.length == 7 && fields[0].equals(SocialConstants.ROUTE_DOMAIN) && PlayerKeys.isValid(fields[1])
                && fields[2].matches("[1-9][0-9]{0,16}") && PlayerKeys.isValid(fields[3]) && PlayerKeys.isValid(fields[4])
                && PlayerKeys.verify(fields[1], text.substring(0, text.lastIndexOf('|')), fields[6]));
        HomeEndpoint.require(fields[5]);

        return new Route(fields[1], Long.parseLong(fields[2]), fields[3], fields[4], fields[5]);
    }

    /**
     * Keeps a redirect for friends whose own home is here.
     * @param request The identity's registration, a tilde and the redirect.
     * @param admit Charges the identity before anything is stored.
     */

    void publish(String request, Consumer<String> admit) {
        int split = request.indexOf('~');

        Refusal.INVALID.unless(split > 0 && request.length() <= SocialConstants.MAX_ROUTE_LENGTH);
        Change start = Change.read(request.substring(0, split));
        String text = request.substring(split + 1);
        Route route = readRoute(text);

        // Require registration work before allocating a relay slot.
        Refusal.OWNER.unless(start.action() == ChangeAction.START && start.version() == 1 && start.root().equals(route.root())
                && start.author().equals(route.root()) && PlayerKeys.isValid(start.value()));
        admit.accept(route.root());

        String slot = ForeignRecords.getRouteSlot(route.root());
        String previous = store.getForeign().get(slot);

        // The same redirect may arrive from several friends.
        if (text.equals(previous)) return;

        Refusal.STALE.unless(previous == null || readRoute(previous).version() < route.version());
        store.getForeign().save(slot, route.root(), text);
    }

    /**
     * Refuses a redirect that does not lead here from a device of the identity.
     * @param route The redirect.
     * @param account The identity.
     */

    void requireArrival(Route route, Profile account) {
        Refusal.OWNER.unless(key.publicKey().equals(route.hub()) && account.devices().contains(route.device()) && settings.isHere(route.address()));
    }

    /**
     * Continues a home's revisions where the old hub stopped.
     * @param route The verified redirect.
     * @param account The identity.
     * @param transaction The homes being changed.
     */

    void arrive(Route route, Profile account, HomeTransaction transaction) {
        HomeState own = transaction.edit(route.root());

        Refusal.STALE.unless(own.getRevision() < route.version() && !account.waitState().isPending());
        own.continueFrom(route.version());
    }

    /**
     * Tells a friend from another hub who moved and who is online.
     * @param command The signed visit, naming up to 32 friends.
     * @param now Epoch second.
     * @return The redirects and activities.
     */

    String visit(SocialCommand command, long now) {
        Refusal.EXPIRED.unless(command.isRecent(now));
        String[] friends = command.value().split(",", -1);

        Refusal.QUOTA.unless(friends.length <= SocialConstants.MAX_VISITS);
        Profile visitor = log.getProfile(command.root());
        Map<String, String> routes = new LinkedHashMap<>();
        Map<String, Activity> activity = new LinkedHashMap<>();

        for (String friend : friends) {
            Refusal.INVALID.unless(PlayerKeys.isValid(friend));
            String route = store.getForeign().get(ForeignRecords.getRouteSlot(friend));

            // Redirects are public, presence is not.
            if (route != null) routes.put(friend, route);
            if (isWelcome(command, visitor, store.get(friend))) activity.put(friend, presence.get(friend, now));
        }

        return SocialJson.write(new Visit(routes, activity));
    }

    /**
     * @param command The signed visit.
     * @param visitor The visitor's identity here, or null.
     * @param home The friend's home, or null.
     * @return Whether the friend shares its presence with the visitor.
     */

    private static boolean isWelcome(SocialCommand command, Profile visitor, HomeState home) {
        // Strangers and blocked players learn nothing.
        if (home == null || home.getBlocks().contains(command.root())) return false;

        Friendship friendship = home.getFriends().get(command.root());

        // Only a provable friendship reaches beyond this hub.
        if (friendship == null || !friendship.isPortable()) return false;

        // A visitor registered here signs with a current device.
        if (visitor != null) return !visitor.deleted() && visitor.devices().contains(command.author());

        // Unknown visitors must hold the key that signed this pair.
        String[] sent = friendship.invite().split("\\|", -1);
        String[] accepted = friendship.accept().split("\\|", -1);

        return (sent[1].equals(command.root()) ? sent[2] : accepted[2]).equals(command.author());
    }
}
