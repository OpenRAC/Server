package com.openrac.hub.social;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.directory.ChangeAction;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.MirrorImage;
import com.openrac.hub.social.model.RecoveryMethod;
import com.openrac.hub.social.model.Route;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.function.Supplier;

/**
 * Reads a launcher's or another hub's request to the homes here and answers it. The text travels in
 * the account packet, with its own signed domains.
 */

final class SocialRequests {
    private static final String FEATURES = "features";

    private final HomeStore store;
    private final NameLog log;
    private final ServerKey key;
    private final SocialLimits limits;
    private final Presence presence;
    private final HomeViews views;
    private final Clans clans;
    private final Relocation relocation;
    private final MirrorReceiver mirrors;
    private final HomeIdentities identities;
    private final HomeRequests requests;
    private final Supplier<HomeTransaction> transactions;

    /**
     * @param homes The homes and everything that acts on them.
     */

    SocialRequests(SocialHomes homes) {
        store = homes.getStore();
        log = homes.getLog();
        key = homes.getKey();
        limits = homes.getLimits();
        presence = homes.getPresence();
        clans = homes.getClans();
        identities = homes.getIdentities();
        transactions = homes::createTransaction;
        views = new HomeViews(store, log, presence, key);
        relocation = new Relocation(store, log, presence, key, homes.getSettings());
        mirrors = new MirrorReceiver(homes.getSettings(), store.getForeign());
        requests = new HomeRequests(store, presence, limits, views, homes.getFriendships(), homes.getCommands(), transactions);
    }

    /**
     * Answers one request.
     * @param request The request.
     * @param now Epoch second.
     * @param journal Takes a verified recovery decision.
     * @return The reply.
     */

    String handle(String request, long now, RecoveryJournal journal) {
        Refusal.INVALID.unless(request.length() <= SocialConstants.MAX_REQUEST_LENGTH && request.matches("[ -~]+"));

        // The launcher asks what this hub can do.
        if (request.equals(FEATURES)) return SocialConstants.REQUEST_VERSION + "," + key.publicKey() + "," + now;

        // Another hub delivers a home's image.
        if (MirrorImages.isImage(request)) {
            mirrors.receive(request, root -> admitForeign(root, now));
            return "ok";
        }

        PublicRequest type = PublicRequest.find(request);

        // Everything else is signed fields.
        return type == null ? answerSigned(request, now, journal) : answerPublic(type, type.getArgument(request), now);
    }

    /**
     * @param type The kind of request.
     * @param argument Its argument.
     * @param now Epoch second.
     * @return The reply.
     */

    private String answerPublic(PublicRequest type, String argument, long now) {
        return switch (type) {
            case LOOKUP -> lookup(argument, now);
            case PUBLISH -> {
                relocation.publish(argument, root -> admitForeign(root, now));
                yield "ok";
            }
            case MOVE -> move(argument, now);
            case CLAN -> SocialJson.write(views.describe(clans.find(argument)));
            case COPY -> getCopy(argument, now);
        };
    }

    /**
     * @param query A key, a number behind a #, or a name.
     * @param now Epoch second.
     * @return The identity's public state.
     */

    private String lookup(String query, long now) {
        Profile account = log.find(query);
        HomeState state = store.getOrEmpty(account.root());

        // Sealed backups must not be collected by the thousand.
        if (!state.getRecovery().getBackup().isEmpty()) limits.takeBackup(account.root(), now);

        return describe(account, now);
    }

    /**
     * Continues a home that comes from another hub.
     * @param argument The signed redirect.
     * @param now Epoch second.
     * @return The identity's public state.
     */

    private String move(String argument, long now) {
        Route route = Relocation.readRoute(argument);
        Profile account = log.find(route.root());

        relocation.requireArrival(route, account);
        limits.takeWrite(route.root(), now);

        HomeTransaction transaction = transactions.get();

        relocation.arrive(route, account, transaction);
        transaction.commit();
        presence.clear(route.root());

        return describe(account, now);
    }

    /**
     * @param slot A record's slot.
     * @param now Epoch second.
     * @return The signed record, or missing.
     */

    private String getCopy(String slot, long now) {
        String record = store.getForeign().get(slot);

        // The launcher asks every mirror it knows.
        if (record == null) return "missing";

        // A former home keeps a signed move here instead of an image.
        if (MirrorImages.isImage(record)) {
            MirrorImage image = MirrorImages.read(record);

            // The same budget as at the primary hub.
            if (!image.backup().isEmpty()) limits.takeBackup(image.root(), now);
        }

        return record;
    }

    /**
     * @param request Fields between bars, the second of which names the identity.
     * @param now Epoch second.
     * @param journal Takes a verified recovery decision.
     * @return The reply.
     */

    private String answerSigned(String request, long now, RecoveryJournal journal) {
        String[] fields = request.split("\\|", -1);

        Refusal.INVALID.unless(fields.length >= 2 && PlayerKeys.isValid(fields[1]));

        // A visitor's own identity may be at another hub.
        if (fields.length == 7 && fields[3].equals(SocialAction.VISIT.getCode())) return relocation.visit(SocialCommand.read(request), now);

        Profile account = log.find(fields[1]);

        identities.reconcile(account.root());

        // The device that asks is not part of the identity yet.
        if (RecoveryRequest.isRecovery(fields)) return recover(RecoveryRequest.read(fields), account, now, journal);

        return requests.handle(SocialCommand.read(request), account, now);
    }

    /**
     * Starts or finishes a recovery.
     * @param request The new device's request.
     * @param account The identity it wants back into.
     * @param now Epoch second.
     * @param journal Takes the verified decision.
     * @return The identity's public state.
     */

    private String recover(RecoveryRequest request, Profile account, long now, RecoveryJournal journal) {
        // Only the hub writes either decision to the log.
        if (request.isStart()) {
            HomeState state = store.getOrEmpty(account.root());

            state.getRecovery().verify(request, account, state, log, now);
            limits.takeWrite(account.root(), now);
            journal.order(account.root(), ChangeAction.PENDING, request.candidate(), request.method(), now);
        } else {
            request.verifyFinish(account, now);
            limits.takeWrite(account.root(), now);
            journal.order(account.root(), ChangeAction.REPLACE, request.candidate(), RecoveryMethod.UNKNOWN, now);
        }

        return describe(log.getProfile(account.root()), now);
    }

    /**
     * @param account An identity.
     * @param now Epoch second.
     * @return Its public state.
     */

    private String describe(Profile account, long now) {
        identities.reconcile(account.root());

        return views.createInfo(account, now);
    }

    /**
     * Charges a record for another hub before it is stored.
     * @param root The identity it belongs to.
     * @param now Epoch second.
     */

    private void admitForeign(String root, long now) {
        limits.takeWrite(root, now);
        store.getQuota().requireForeign(root);
    }
}
