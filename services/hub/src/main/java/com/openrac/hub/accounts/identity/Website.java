package com.openrac.hub.accounts.identity;

import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.AccountStore;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.home.ProfileStore;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin.WebOp;
import com.openrac.net.packets.model.Admin.WebReply;
import com.openrac.net.packets.model.Admin.WebRequest;
import com.openrac.net.packets.model.WebNetwork;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The directory lock orders web reservations, device signatures and key binding. */

final class Website {
    private final Directory directory;
    private final AccountStore store;
    private final ProfileStore homes;
    private final Map<String, AccountStore.Hold> holds = new HashMap<>();
    private final LinkedHashMap<String, Challenge> pending = new LinkedHashMap<>();
    private final Map<String, String> polls = new HashMap<>();
    private final LinkedHashMap<String, Attempts> failures = new LinkedHashMap<>();

    Website(Directory directory, AccountStore store, ProfileStore homes) {
        this.directory = directory;
        this.store = store;
        this.homes = homes;
        for (AccountStore.Hold hold : store.holds()) holds.put(Names.skeleton(hold.name()), hold);
    }

    /** A previous display still reserves its entire confusable family. */

    String held(String name, long now) {
        AccountStore.Hold prior = holds.get(Names.skeleton(name));
        // Expired spellings become available without a sweep.
        if (prior == null || prior.until() <= now) return "free";

        return prior.name().equalsIgnoreCase(name) ? "taken" : "close";
    }

    /** Charge migration failures to the spelling across all source addresses. */

    void attempt(String name, long now) {
        String key = Names.skeleton(name);
        while (!failures.isEmpty() && failures.firstEntry().getValue().until <= now) failures.pollFirstEntry();
        // Invented names must never close migration for a new player.
        if (failures.size() >= 10000 && !failures.containsKey(key)) failures.pollFirstEntry();
        Attempts attempts = failures.computeIfAbsent(key, ignored -> new Attempts(now + 600));
        Change.require(attempts.count < 5, "busy");
        attempts.count++;
    }

    /** Only the API supplies browser authorizations on the signed control channel. */

    WebReply handle(WebRequest request, long now) {
        String value = request.value();
        long id = request.account();
        return switch (request.operation()) {
            case CHECK -> new WebReply(directory.check(value, "", now), 0);
            case REGISTER -> {
                Change.require(AdminController.policy().settings().signupsOpen(), "busy");
                available(value, now);
                Account account = store.register(value, request.proof());
                Change.require(account != null, "taken");
                if (store instanceof MemoryAccountStore memory) memory.signedIn(account.id(), java.time.Instant.ofEpochSecond(now));

                directory.reserve(value);
                yield new WebReply("ok", account.id());
            }
            case RENAME, DELETE -> {
                String[] proof = request.proof().split(":", 3);
                Change.require(proof.length == 3 && PlayerKeys.valid(proof[0]), "password");
                Account previous = store.find(proof[2]);
                Change.require(previous != null && previous.id() == id && store.binding(id) != null, "linked");
                // Key owners use the signed journal once bound.
                if (request.operation() == WebOp.RENAME) Change.require(!value.isEmpty(), "invalid");
                else Change.require(value.isEmpty(), "invalid");

                String old = previous.name();
                String skeleton = Names.skeleton(old);
                long until = now + NameLog.HOLD;
                if (!value.isEmpty()) {
                    // A single undo keeps both holds until the original deadline.
                    List<AccountStore.Hold> previousNames = holds.values().stream()
                            .filter(hold -> hold.account() == id && hold.until() > now).toList();
                    if (previousNames.isEmpty()) available(value, now);
                    else {
                        Change.require(previousNames.size() == 1 && previousNames.getFirst().name().equals(value), "cooldown");
                        until = previousNames.getFirst().until();
                    }
                }

                AccountStore.Hold hold = new AccountStore.Hold(old, id, until);
                store.release(hold, value, proof[0], proof[1]);
                directory.unreserve(old);
                holds.put(skeleton, hold);
                // Deletion retains only the reservation.
                if (!value.isEmpty()) directory.reserve(value);

                yield new WebReply("ok", id);
            }
            case RETAIN -> {
                if (store instanceof MemoryAccountStore memory) memory.retain(id);

                yield new WebReply("ok", id);
            }
            case SIGNED_IN -> {
                Account account = store.find(value);
                Change.require(account != null && account.id() == id, "password");
                if (store instanceof MemoryAccountStore memory && memory.binding(id) != null) {
                    Change.require(memory.binding(id).equals(request.proof()), "password");
                    memory.signedIn(id, java.time.Instant.ofEpochSecond(now));
                }

                yield new WebReply("ok", id);
            }
            case PASSWORD -> {
                // PostgreSQL shares the credential table with the API.
                if (store instanceof MemoryAccountStore memory) {
                    memory.signedIn(id, java.time.Instant.ofEpochSecond(now));
                    memory.password(id, request.proof());
                }

                yield new WebReply("ok", id);
            }
            case START -> {
                expire(now);
                String[] fields = value.split(":", 3);
                Change.require(fields.length == 3 && fields[0].matches("[A-Z2-7]{8}") && PlayerKeys.valid(fields[1])
                        && !fields[2].isBlank() && PlayerKeys.valid(request.proof()), "invalid");
                Change.require(!pending.containsKey(fields[0]) && !polls.containsKey(request.proof()), "busy");
                if (pending.size() >= 4096) removeFirst();

                polls.put(request.proof(), fields[0]);
                String origin = HexFormat.of().formatHex(fields[2].getBytes(StandardCharsets.UTF_8));
                String message = "openrac-web-v1:" + directory.getKey().publicKey() + ":" + fields[0] + ":" + origin
                        + ":" + AdminController.nonce();
                pending.put(fields[0], new Challenge(message, request.proof(), fields[1], now + 120));
                yield new WebReply("ok", 0);
            }
            case POLL -> poll(request.proof(), now);
            default -> homes.web(request, now);
        };
    }

    /** Recheck availability inside the writer lock, after browser work. */

    private void available(String name, long now) {
        String status = directory.check(name, "", now);
        Change.require(status.equals("free"), status);
    }

    /** Only an active linked device may approve a browser session. */

    String answer(String value, long now, InetAddress address) {
        String[] fields = value.split(":", -1);
        Challenge item = pending.get(fields[0]);
        Change.require(item != null && item.until > now && item.device.isEmpty(), "expired");
        // Recompute on answer so a changed network cannot reuse the display.
        boolean near = address != null && AdminController.matches(item.network,
                WebNetwork.digest(directory.networkKey(), fields[0], address.getAddress()));
        String message = item.message + (near ? ":near:" : ":far:") + item.until;
        // A manual code and a deep link request the same text.
        if (fields.length == 1) return message;

        Change.require(fields.length == 4 && PlayerKeys.verify(fields[2], message + ":" + fields[1] + ":" + fields[2], fields[3]), "owner");
        Profile account = directory.getLog().lookup(fields[1]);
        Change.require(account.id() > 0 && account.root().equals(fields[1]) && account.devices().contains(fields[2]), "owner");
        item.root = account.root();
        item.device = fields[2];
        return "ok";
    }

    /** The two indexes share the same lifetime and eviction order. */

    private void removeFirst() {
        polls.remove(pending.pollFirstEntry().getValue().poll);
    }

    private void expire(long now) {
        while (!pending.isEmpty() && pending.firstEntry().getValue().until <= now) removeFirst();
    }

    /** Bind approval to the initiating browser, including its origin and id. */

    private WebReply poll(String proof, long now) {
        expire(now);
        String code = polls.get(proof);
        if (code == null) return new WebReply("expired", 0);

        Challenge item = pending.get(code);
        // Keep the challenge until the launcher approves.
        if (item.device.isEmpty()) return new WebReply("pending", 0);

        pending.remove(code);
        polls.remove(proof);
        Profile account = directory.getLog().profile(item.root);
        // Recovery or revocation can race a browser poll.
        if (account != null && account.devices().contains(item.device)) return new WebReply("approved", account.id());

        return new WebReply("expired", 0);
    }

    /** One migration throttle window. */

    private static final class Attempts {
        final long until;
        int count;

        Attempts(long until) {
            this.until = until;
        }
    }

    /** An ephemeral approval contains only a digest of the polling credential. */

    private static final class Challenge {
        final String message;
        final String poll;
        final String network;
        final long until;
        String root = "";
        String device = "";

        Challenge(String message, String poll, String network, long until) {
            this.message = message;
            this.poll = poll;
            this.network = network;
            this.until = until;
        }
    }
}
