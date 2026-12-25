package com.openrac.hub.website;

import com.openrac.common.database.accounts.AccountDao;
import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.reservations.HoldRow;
import com.openrac.common.database.reservations.ReservationDao;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.directory.NameReservations;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.time.Instant;
import java.util.List;

/**
 * Names the website reserves for its accounts until a player's key takes them over. It only runs
 * under the directory's lock.
 */

public final class WebsiteAccounts {
    private final AccountDao accounts;
    private final ReservationDao stored;
    private final NameReservations reservations;

    /**
     * @param storage The hub's accounts.
     * @param reservations The names the directory keeps for them.
     */

    public WebsiteAccounts(HubStorage storage, NameReservations reservations) {
        this.accounts = storage.getAccounts();
        this.stored = storage.getReservations();
        this.reservations = reservations;
    }

    /**
     * Runs one account operation.
     * @param request The operation, already authenticated by the API.
     * @param now Epoch second.
     * @return Safe reply.
     */

    public WebReply handle(WebRequest request, long now) {
        return switch (request.operation()) {
            case CHECK -> new WebReply(reservations.getStatus(request.value(), "", now).getCode(), 0);
            case REGISTER -> register(request, now);
            case RENAME, DELETE -> release(request, now);
            case RETAIN -> retain(request.account());
            case SIGNED_IN -> signIn(request, now);
            case PASSWORD -> changePassword(request, now);
            default -> throw Refusal.INVALID.create();
        };
    }

    /**
     * @param request The name and its new password's hash.
     * @param now Epoch second.
     * @return The new account.
     */

    private WebReply register(WebRequest request, long now) {
        String name = request.value();

        Refusal.PAUSED.unless(PolicyController.getPolicy().settings().signupsOpen());
        reservations.getStatus(name, "", now).requireFree();
        AccountRow account = stored.insert(name, request.proof());

        Refusal.TAKEN.unless(account != null);
        stored.signIn(account.id(), request.proof(), Instant.ofEpochSecond(now));
        reservations.reserve(name);

        return new WebReply("ok", account.id());
    }

    /**
     * Renames or deletes an account no key holds yet. Key owners use the signed journal.
     * @param request The new name, empty for a deletion, and the proof: a session digest, a password
     *                digest and the current name.
     * @param now Epoch second.
     * @return The account.
     */

    private WebReply release(WebRequest request, long now) {
        long id = request.account();
        String next = request.value();
        String[] proof = request.proof().split(":", 3);

        Refusal.PASSWORD.unless(proof.length == 3 && PlayerKeys.isValid(proof[0]));
        AccountRow account = accounts.find(proof[2]);

        Refusal.LINKED.unless(account != null && account.id() == id && stored.findCredential(id) != null);
        Refusal.INVALID.unless(next.isEmpty() == (request.operation() == WebOperation.DELETE));

        String name = account.name();
        HoldRow hold = new HoldRow(name, id, getHoldEnd(id, next, now));

        stored.release(hold, next, proof[0], proof[1]);
        reservations.release(name);
        reservations.hold(hold);

        // Deletion retains only the hold.
        if (!next.isEmpty()) reservations.reserve(next);

        return new WebReply("ok", id);
    }

    /**
     * @param account The account letting its name go.
     * @param next Its new name, or empty.
     * @param now Epoch second.
     * @return When others may have the old name.
     */

    private long getHoldEnd(long account, String next, long now) {
        List<HoldRow> holds = next.isEmpty() ? List.of() : reservations.findHolds(account, now);

        // A single undo keeps both holds until the original deadline.
        if (!holds.isEmpty()) {
            Refusal.COOLDOWN.unless(holds.size() == 1 && holds.getFirst().name().equals(next));
            return holds.getFirst().until();
        }

        // Recheck availability inside the writer lock, after browser work.
        if (!next.isEmpty()) reservations.getStatus(next, "", now).requireFree();

        return now + DirectoryConstants.NAME_HOLD_SECONDS;
    }

    /**
     * @param account An account with a staff grant or a ban on its way.
     * @return The account.
     */

    private WebReply retain(long account) {
        stored.protect(account);

        return new WebReply("ok", account);
    }

    /**
     * @param request The account's name and the password hash the website checked.
     * @param now Epoch second.
     * @return The account.
     */

    private WebReply signIn(WebRequest request, long now) {
        AccountRow account = accounts.find(request.value());

        Refusal.PASSWORD.unless(account != null && account.id() == request.account()
                && stored.signIn(account.id(), request.proof(), Instant.ofEpochSecond(now)));

        return new WebReply("ok", request.account());
    }

    /**
     * @param request The account and its new password's hash.
     * @param now Epoch second.
     * @return The account.
     */

    private WebReply changePassword(WebRequest request, long now) {
        stored.updateCredential(request.account(), request.proof(), Instant.ofEpochSecond(now));

        return new WebReply("ok", request.account());
    }
}
