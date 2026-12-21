package com.openrac.hub.home;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.model.Invitation;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

/**
 * Runs under the Directory writer lock. Only an active device may change a row,
 * and only at its next revision. A transaction copies just the affected accounts.
 * Mirrors cannot issue identity changes.
 */
public final class ProfileStore {
    static final Gson json = new GsonBuilder().disableHtmlEscaping().create();
    private final ServerKey key;
    private final NameLog log;
    private final HomeStorage storage;
    private final String address;
    private final Set<String> destinations;
    private final Set<String> authorities;
    private final Map<String, State> players = new LinkedHashMap<>();
    private final Map<String, String> mirrors = new HashMap<>();
    private final Presence presence = new Presence();
    private final AtomicBoolean sending = new AtomicBoolean();
    private final LinkedHashSet<String> dirty = new LinkedHashSet<>();

    /** The two signed decisions establishing a friendship. */

    record Pair(long since, String invite, String accept) {}

    /** Private clan membership and the latest bulletin. */

    record Clan(long id, String name, String leader, List<String> members, int messageId, String message) {}

    /** The clan identity visible to other players. */

    record PublicClan(long id, String name, long leaderId, String leader) {}

    /** The primary hub's mutable state for one account. */

    static final class State {
        long revision;
        long identity;
        String decision = "";
        String profile = "";
        List<String> homes = List.of();
        Set<String> pending = new LinkedHashSet<>();
        EncryptedBlobStore blob = new EncryptedBlobStore(0, "");
        Recovery recovery = new Recovery();
        Map<String, Pair> friends = new LinkedHashMap<>();
        Set<String> blocks = new LinkedHashSet<>();
        Inbox inbox = new Inbox();
        boolean visible;
        long lastSent;
        Clan clan;
        Map<String, Long> invited = new LinkedHashMap<>();
        Map<String, Clans.Challenge> challenges = new LinkedHashMap<>();
    }

    /** A signed request against an expected social revision. */

    record Command(String root, String author, String action, long version, String value, String signed) {
        static Command parse(String text, String[] f) {
            require(f.length == 7 && f[0].equals("openrac-social-v1") && PlayerKeys.valid(f[1]) &&
                    f[4].matches("0|[1-9][0-9]{0,17}"), "invalid");
            require(PlayerKeys.verify(f[2], text.substring(0, text.lastIndexOf('|')), f[6]), "owner");
            return new Command(f[1], f[2], f[3], Long.parseLong(f[4]), f[5], text);
        }
    }

    /**
     * Loads existing homes and reconciles their identity revisions.
     * @param key Hub signing identity.
     * @param log Verified directory journal.
     * @param storage Sealed social rows.
     */

    public ProfileStore(ServerKey key, NameLog log, HomeStorage storage) {
        this(key, log, storage, Environment.getString("HOME_ADDRESS", ""),
                endpoints(Environment.getString("HOME_MIRRORS", "")), endpoints(Environment.getString("HOME_AUTHORITIES", "")));
    }

    ProfileStore(ServerKey key, NameLog log, HomeStorage storage, String address, Set<String> destinations, Set<String> authorities) {
        this.key = key;
        this.log = log;
        this.storage = storage;
        this.address = address;
        this.destinations = destinations;
        this.authorities = authorities;
        storage.load(key, (slot, text) -> {
            if (slot.contains("/")) mirrors.put(slot, text);
            else {
                State state = json.fromJson(text, State.class);
                players.put(slot, state);
                if (!state.pending.isEmpty()) dirty.add(slot);
            }
        });
        /* The identity journal commits first. A crash between that and the
         * outbox transaction must not leave an old policy or a live deleted row. */
        for (String root : List.copyOf(players.keySet())) reconcile(root);
    }

    private static Set<String> endpoints(String csv) {
        return csv.isEmpty() ? Set.of() : new HashSet<>(List.of(csv.split(",")));
    }

    static void require(boolean ok, String code) {
        if (!ok) throw new IllegalArgumentException(code);
    }

    /** Collects all affected accounts for one atomic write. */

    final class Transaction {
        final Map<String, State> changes = new LinkedHashMap<>();

        State edit(String root) {
            return changes.computeIfAbsent(root, id -> {
                State previous = players.get(id);
                return previous == null ? new State() : json.fromJson(json.toJson(previous), State.class);
            });
        }

        void commit() {
            Map<String, String> rows = new HashMap<>();
            changes.forEach((root, state) -> {
                state.revision++;
                state.identity = log.profile(root).version();
                state.pending.addAll(secondaries(state.homes));
                rows.put(root, json.toJson(state));
            });
            storage.save(rows);
            players.putAll(changes);
            changes.forEach((root, state) -> {
                if (!state.pending.isEmpty()) dirty.add(root);
            });
        }
    }

    private static List<String> secondaries(List<String> homes) {
        return homes.isEmpty() ? List.of() : homes.subList(1, homes.size());
    }

    /**
     * Replays any outstanding directory changes for a home.
     * @param root Public account root.
     */

    public synchronized void reconcile(String root) {
        State state = players.get(root);
        Profile account = log.profile(root);
        if (state == null || account == null || account.version() == state.identity) return;
        // A missed change is reconstructed only from the verified public journal.
        for (long n = log.size(); n > 0; n--) {
            String line = log.entry(n);
            if (line == null || !line.contains("openrac-id-v1:" + root + ":")) continue;
            String signed = line.split(":", 6)[5];
            Change change = Change.read(signed.substring(0, signed.lastIndexOf(':')));
            if (change.root().equals(root) && change.version() > state.identity) {
                identity(account, change);
                return;
            }
        }
        throw new IllegalStateException("Home revision is ahead of the directory.");
    }

    /** Called only after the authenticated name journal is durable. */
    public synchronized void identity(Profile account, Change change) {
        String root = account.root();
        if (!players.containsKey(root)) return;
        Transaction tx = new Transaction();
        State state = tx.edit(root);
        String action = change.action();
        if (account.deleted()) {
            for (String other : List.copyOf(players.keySet())) {
                State peer = players.get(other);
                if (peer.friends.containsKey(root) || peer.blocks.contains(root) || peer.invited.containsKey(root)
                        || peer.inbox.items.values().stream().anyMatch(m -> m.from().equals(root))) {
                    unlink(tx.edit(other), root);
                    tx.edit(other).blocks.remove(root);
                }
            }
            if (state.clan != null) Clans.leave(tx, root, state.clan);
            State deleted = new State();
            deleted.revision = state.revision;
            deleted.pending.addAll(state.pending);
            deleted.pending.addAll(secondaries(state.homes));
            deleted.decision = change.signed();
            tx.changes.put(root, deleted);
            presence.poll(root, false, 0);
        } else if (Set.of("recover", "replace", "cancel", "pending").contains(action)) {
            state.decision = change.signed();
            if (action.equals("recover") || action.equals("replace")) {
                state.recovery = new Recovery();
                state.visible = false;
                presence.poll(root, false, 0);
            }
        }
        tx.commit();
        if (account.deleted() || Set.of("pending", "replace", "cancel", "recover").contains(action))
            Log.debug("home identity action=" + action + " account=" + account.id() + " version=" + account.version());
    }

    /** A delivery in flight never holds up a login or a veto. */
    public void replicate() {
        if (!sending.compareAndSet(false, true)) return;
        try {
            List<String> batch;
            synchronized (this) {
                batch = dirty.stream().limit(16).toList();
            }
            for (String root : batch) {
                List<Replication.Delivery> jobs;
                synchronized (this) {
                    State state = players.get(root);
                    dirty.remove(root);
                    if (!state.pending.isEmpty()) dirty.add(root);
                    /* The public journal can advance just before identity() obtains
                     * this lock. Never sign two images at the same social revision. */
                    Profile account = log.profile(root);
                    if (account.version() != state.identity) continue;
                    jobs = state.pending.stream().filter(destinations::contains)
                            .map(target -> Replication.export(key, account, state, target)).toList();
                }
                for (Replication.Delivery job : jobs) {
                    try {
                        Replication.deliver(job);
                        synchronized (this) {
                            State latest = players.get(root);
                            if (latest.revision != job.revision()) continue;
                            State ack = json.fromJson(json.toJson(latest), State.class);
                            ack.pending.remove(job.target());
                            storage.save(Map.of(root, json.toJson(ack)));
                            players.put(root, ack);
                            if (ack.pending.isEmpty()) dirty.remove(root);
                        }
                    } catch (IOException | RuntimeException e) {
                        Log.debug("home mirror retry revision=" + job.revision());
                    }
                }
            }
        } finally {
            sending.set(false);
        }
    }

    /** Existing ACCOUNT/IDENTITY framing, with a separate signed domain for social commands. */
    public synchronized String request(String request, long now, BiConsumer<String, String> journal) {
        require(request.length() <= 31500 && request.matches("[ -~]+"), "invalid");
        if (request.startsWith("lookup:")) return info(log.lookup(request.substring(7)), now);
        if (request.startsWith("clan:")) {
            String query = request.substring(5);
            for (State player : players.values()) {
                Clan clan = player.clan;
                if (clan == null || !(query.equals("#" + clan.id) || query.equalsIgnoreCase(clan.name))) continue;
                Profile leader = log.lookup(clan.leader);
                return json.toJson(new PublicClan(clan.id, clan.name, leader.id(), leader.display()));
            }
            throw new IllegalArgumentException("missing");
        }
        if (request.startsWith("openrac-mirror-v1|")) {
            Replication.receive(request, authorities, address, mirrors, storage);
            return "ok";
        }
        if (request.startsWith("copy:")) return mirrors.getOrDefault(request.substring(5), "missing");
        String[] f = request.split("\\|", -1);
        require(f.length >= 2 && PlayerKeys.valid(f[1]), "invalid");
        Profile account = log.lookup(f[1]);
        reconcile(account.root());
        State state = players.getOrDefault(account.root(), new State());
        if (f[0].equals("openrac-recovery-v1") || f[0].equals("openrac-finish-v1")) {
            boolean begin = f[0].equals("openrac-recovery-v1");
            String candidate = begin ? state.recovery.verify(f, account, state, log, now) : Recovery.finish(f, account, now);
            journal.accept(begin ? "pending" : "replace", candidate);
            return info(log.profile(account.root()), now);
        }
        Command command = Command.parse(request, f);
        require(account.devices().contains(command.author), "owner");
        if (command.action.equals("poll") || command.action.equals("read") || command.action.equals("fetch")) {
            require(Math.abs(now - command.version) <= 90 && command.value.matches("[0-9a-f]{32}"), "expired");
            if (command.action.equals("fetch")) return json.toJson(state.blob);
            if (command.action.equals("poll")) presence.poll(command.root, state.visible, now);
            return view(state, now);
        }
        if (command.version != state.revision + 1) {
            if (!command.action.equals("visible"))
                Log.debug("home stale account=" + account.id() + " revision=" + state.revision);
            throw new IllegalArgumentException("stale");
        }
        Transaction tx = new Transaction();
        State own = tx.edit(account.root());
        apply(command, account, own, tx, now);
        tx.commit();
        if (!own.visible) presence.poll(account.root(), false, now);
        if (!command.action.equals("visible"))
            Log.debug("home commit action=" + command.action + " account=" + account.id() + " revision=" + own.revision);
        return view(own, now);
    }

    private void apply(Command c, Profile account, State own, Transaction tx, long now) {
        require(c.action.equals("blob") || c.signed.length() <= 4096, "quota");
        switch (c.action) {
            case "profile" -> {
                String[] data = c.value.split(";", -1);
                require(data.length == 2 && data[0].equals(HexFormat.of().formatHex(account.display().getBytes(StandardCharsets.US_ASCII))), "owner");
                List<String> homes = List.of(data[1].split(",", -1));
                require(homes.size() <= 3 && new HashSet<>(homes).size() == homes.size(), "quota");
                for (String endpoint : homes) validateEndpoint(endpoint);
                require((address.isEmpty() ? homes.size() == 1 : homes.getFirst().equals(address))
                        && destinations.containsAll(secondaries(homes)), "home");
                own.pending.addAll(secondaries(own.homes));
                own.homes = homes;
                own.profile = c.signed;
            }
            case "blob", "clear" -> own.blob = EncryptedBlobStore.write(c, own.blob.version());
            case "backup", "trust" -> {
                require(account.waitState().candidate().isEmpty(), "wait");
                own.recovery.configure(c, own, now);
            }
            case "visible" -> {
                require(Set.of("0", "1").contains(c.value), "invalid");
                own.visible = c.value.equals("1");
            }
            case "invite", "join", "clanInvite" -> send(c, own, tx, now);
            case "dismiss", "accept" -> {
                Inbox.Message item = own.inbox.take(c.value, now);
                if (item.kind().equals("clanInvite")) tx.edit(item.from()).invited.remove(c.root);
                if (c.action.equals("dismiss")) return;
                State other = tx.edit(item.from());
                require(!own.blocks.contains(item.from()) && !other.blocks.contains(c.root), "owner");
                if (item.kind().equals("clanInvite")) {
                    require(account.id() > 0 && other.clan != null && other.clan.leader.equals(item.from()), "owner");
                    Clans.join(tx, c.root, own, other, item.text());
                } else {
                    require(item.kind().equals("invite") && !own.friends.containsKey(item.from()), "invalid");
                    require(own.friends.size() < 32 && other.friends.size() < 32, "quota");
                    Pair pair = new Pair(now, item.signed(), c.signed);
                    own.friends.put(item.from(), pair);
                    other.friends.put(c.root, pair);
                    other.inbox.items.remove("invite" + c.root);
                }
            }
            case "revoke", "block", "unblock" -> {
                Profile target = log.lookup(c.value);
                require(!target.root().equals(c.root), "owner");
                if (c.action.equals("unblock")) {
                    require(own.blocks.remove(target.root()), "missing");
                    return;
                }
                State other = tx.edit(target.root());
                if (c.action.equals("revoke")) {
                    // Cancelling a friendship does not cancel unrelated clan invitations.
                    require(own.friends.containsKey(target.root()) || other.inbox.items.containsKey("invite" + c.root)
                            || own.inbox.items.containsKey("invite" + target.root()), "missing");
                } else {
                    require(!own.blocks.contains(target.root()), "linked");
                    own.invited.remove(target.root());
                    other.invited.remove(c.root);
                    own.challenges.remove(target.root());
                    other.challenges.remove(c.root);
                    own.inbox.remove(target.root());
                    other.inbox.remove(c.root);
                }
                unfriend(own, target.root());
                unfriend(other, c.root);
                if (c.action.equals("block")) {
                    require(own.blocks.size() < 32, "quota");
                    own.blocks.add(target.root());
                }
            }
            default -> Clans.apply(c, account, own, tx, players, now);
        }
    }

    static void validateEndpoint(String endpoint) {
        require(endpoint.matches("([a-zA-Z0-9.-]{1,253}|\\[[a-fA-F0-9:]{2,45}\\]):[1-9][0-9]{0,4}")
                && Integer.parseInt(endpoint.substring(endpoint.lastIndexOf(':') + 1)) <= 65535, "home");
    }

    private void send(Command c, State own, Transaction tx, long now) {
        String[] data = c.value.split(",", -1);
        boolean join = c.action.equals("join");
        require(data.length == (join ? 3 : 2) && data[1].matches("[0-9]{1,12}") && PlayerKeys.valid(data[0]), "invalid");
        String peer = log.lookup(data[0]).root();
        require(!peer.equals(c.root) && !own.blocks.contains(peer), "owner");
        State target = tx.edit(peer);
        require(!target.blocks.contains(c.root), "owner");
        require(own.lastSent == 0 || now >= own.lastSent + 5, "quota");
        String text = "";
        if (join) {
            require(own.friends.containsKey(peer), "owner");
            require(data[2].matches("[0-9a-f]{2,512}"), "invalid");
            text = new String(HexFormat.of().parseHex(data[2]), StandardCharsets.US_ASCII);
            String[] invitation = text.split(" ", -1);
            require(invitation.length == 1 || invitation.length == 2 && Invitation.valid(invitation[1]), "invalid");
            validateEndpoint(invitation[0]);
        } else if (c.action.equals("clanInvite")) {
            require(own.clan != null && own.clan.leader.equals(c.root) && target.clan == null
                    && log.lookup(peer).id() > 0, "owner");
            own.invited.values().removeIf(deadline -> deadline <= now);
            require(own.invited.size() < Inbox.LIMIT, "quota");
            own.invited.put(peer, Long.parseLong(data[1]));
            text = own.clan.name;
        } else require(!own.friends.containsKey(peer), "linked");
        target.inbox.send(c, text, now, Long.parseLong(data[1]));
        own.lastSent = now;
    }

    private static void unlink(State state, String root) {
        state.inbox.remove(root);
        state.invited.remove(root);
        unfriend(state, root);
    }

    private static void unfriend(State state, String root) {
        state.inbox.items.remove("invite" + root);
        state.inbox.items.remove("join" + root);
        state.friends.remove(root);
        if (state.recovery.trustees.contains(root)) {
            state.recovery.trustees = List.of();
            state.recovery.policy = state.revision + 1;
        }
    }

    /** Public identity and recovery status returned by account lookup. */

    record Info(String root, String name, long id, long version, long revision, long policy, String candidate, long ready, long blocked,
                long recovered, String backup, String hub, long now, String profile) {}

    private String info(Profile p, long now) {
        reconcile(p.root());
        State s = players.getOrDefault(p.root(), new State());
        return json.toJson(new Info(p.root(), p.display(), p.id(), p.version(), s.revision, s.recovery.policy,
                p.waitState().candidate(), p.waitState().ready(), p.waitState().blocked(), p.recovered(),
                s.recovery.backup, key.publicKey(), now, s.profile));
    }

    /** A directory entry with visibility filtered for the requester. */

    record Person(String root, String name, long id, long since, boolean online) {}

    /** A delivered invitation with its sender and expiry. */

    record Note(Person from, String id, String kind, String text, long expires) {}

    /** A challenge and the opposing clan's public details. */

    record Match(Clans.Challenge request, PublicClan opponent) {}

    /** Membership and pending invitations visible to a clan member. */

    record Roster(long id, String name, String leader, List<Person> members, List<Person> invited,
                  int messageId, String message, List<Match> matches) {}

    /** An account's current private social projection. */

    record View(long revision, long blob, String hash, boolean visible, List<Person> friends, List<Person> blocks,
                List<Note> inbox, List<String> trusted, Roster clan, int unsynced) {}

    private Person person(String root, long since, long now) {
        Profile p = log.lookup(root);
        return new Person(root, p.display(), p.id(), since, since > 0 && presence.online(root, now));
    }

    private String view(State state, long now) {
        List<Person> friends = new ArrayList<>();
        state.friends.forEach((id, pair) -> friends.add(person(id, pair.since, now)));
        List<Person> blocks = state.blocks.stream().map(id -> person(id, 0, now)).toList();
        List<Note> inbox = state.inbox.items.values().stream().filter(m -> m.expires() > now)
                .map(m -> new Note(person(m.from(), 0, now), m.id(), m.kind(), m.text(), m.expires())).toList();
        Clan clan = state.clan;
        List<Match> matches = new ArrayList<>();
        state.challenges.forEach((leader, challenge) -> {
            if (challenge.expires() <= now) return;
            Clan other = players.get(leader).clan;
            if (other == null || !other.leader.equals(leader)) return;
            Profile opponent = log.lookup(leader);
            matches.add(new Match(challenge, new PublicClan(other.id, other.name, opponent.id(), opponent.display())));
        });
        Roster roster = clan == null ? null : new Roster(clan.id, clan.name, clan.leader,
                clan.members.stream().map(id -> person(id, 0, now)).toList(),
                state.invited.entrySet().stream().filter(entry -> entry.getValue() > now)
                        .map(entry -> person(entry.getKey(), 0, now)).toList(), clan.messageId, clan.message, matches);
        return json.toJson(new View(state.revision, state.blob.version(), PlayerKeys.hash(state.blob.signed()),
                state.visible, friends, blocks,
                inbox, state.recovery.trustees, roster, state.pending.size()));
    }
}
