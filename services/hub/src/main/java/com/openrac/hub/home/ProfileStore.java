package com.openrac.hub.home;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import com.openrac.hub.accounts.AccountStore.Friendship;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.accounts.identity.RecoveryWait;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.Invitation;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * Runs under the Directory writer lock. Device edits and administrative decisions
 * check the revision. A transaction copies just the affected accounts.
 * Mirrors cannot issue identity changes.
 */
public final class ProfileStore {
    static final Gson json = new GsonBuilder().disableHtmlEscaping().create();
    public final SocialLimits limits = new SocialLimits();
    private final ServerKey key;
    private final NameLog log;
    private final HomeStorage storage;
    private final HomeQuota quota;
    private final LongSupplier ticks;
    private final String address;
    private final Set<String> destinations;
    private final Set<String> authorities;
    private final Map<String, State> players = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<String, MirrorHealth> health = new HashMap<>();
    private final Map<String, String> mirrors = new HashMap<>();
    private final Presence presence = new Presence();
    private final AtomicBoolean sending = new AtomicBoolean();
    private final LinkedHashSet<String> dirty = new LinkedHashSet<>();

    /** The two signed decisions establishing a friendship. */

    record Pair(long since, String invite, String accept, String inviter, String recipient) {
        Pair(long since, String invite, String accept) {
            this(since, invite, accept, "", "");
        }
    }

    /** Extra columns are separate so old readers still fit the account frame. */
    record Details(long revision, List<Person> outgoing, Set<String> devices, Map<String, Presence.Activity> activity,
                   Map<String, String> proofs, String tag, Map<String, String> carried) {}

    /** Private clan membership and the latest bulletin. */

    record Clan(long id, String name, String leader, List<String> members, int messageId, String message, long revision) {
        /** Give every publication a distinct JSON-safe revision across leadership changes. */

        Clan(long id, String name, String leader, List<String> members, int messageId, String message) {
            this(id, name, leader, members, messageId, message, ThreadLocalRandom.current().nextLong(2, 1L << 52));
        }

        /** Older stored rosters share the reserved initial revision. */

        Clan {
            if (revision == 0) revision = 1;
        }
    }

    /** The clan identity visible to other players. */

    record PublicClan(long id, String name, long leaderId, String leader) {}

    /** The primary hub's mutable state for one account. */

    static final class State {
        long revision;
        long identity;
        String decision = "";
        String recoveryMethod = "UNKNOWN";
        String profile = "";
        List<String> homes = List.of();
        Set<String> pending = new LinkedHashSet<>();
        EncryptedBlobStore blob = new EncryptedBlobStore(0, "");
        Recovery recovery = new Recovery();
        Map<String, Pair> friends = new LinkedHashMap<>();
        Map<String, String> carried = new LinkedHashMap<>();
        Set<String> imported = new LinkedHashSet<>();
        Set<String> blocks = new LinkedHashSet<>();
        Inbox inbox = new Inbox();
        boolean visible;
        transient long nextSend;
        Clan clan;
        String tag = "";
        Map<String, Long> outgoing = new LinkedHashMap<>();
        Map<String, String> approval = new LinkedHashMap<>();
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
        this(key, log, storage, com.openrac.utils.Clock::now);
    }

    /** The invitation quota uses elapsed milliseconds, independent of signed expiry times. */
    public ProfileStore(ServerKey key, NameLog log, HomeStorage storage, LongSupplier ticks) {
        this(key, log, storage, Environment.getString("HOME_ADDRESS", ""),
                endpoints(Environment.getString("HOME_MIRRORS", "")), endpoints(Environment.getString("HOME_AUTHORITIES", "")),
                Environment.getInt("HOME_MAX_PLAYERS", 100000), Environment.getBoolean("HOME_LOCAL_ONLY", false), ticks);
    }

    ProfileStore(ServerKey key, NameLog log, HomeStorage storage, String address, Set<String> destinations, Set<String> authorities,
                 int maximum, boolean local, LongSupplier ticks) {
        this.ticks = ticks;
        quota = new HomeQuota(log, maximum, local);
        this.key = key;
        this.log = log;
        this.storage = storage;
        this.address = address;
        this.destinations = destinations;
        this.authorities = authorities;
        storage.load(key, (slot, text) -> {
            quota.remember(slot.substring(slot.lastIndexOf('/') + 1));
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
                if (previous == null) return new State();
                State copy = json.fromJson(json.toJson(previous), State.class);
                copy.nextSend = previous.nextSend;
                return copy;
            });
        }

        /** Only a committed transaction spends this player's invitation slot. */
        void invite(State own) {
            long now = ticks.getAsLong();
            require(now >= own.nextSend, "quota");
            own.nextSend = now + 5000;
        }

        void commit() {
            require(quota.fits(changes.keySet()), "quota");
            Map<String, String> rows = new HashMap<>();
            changes.forEach((root, state) -> {
                state.revision++;
                state.identity = log.profile(root).version();
                state.pending.addAll(secondaries(state.homes));
                rows.put(root, json.toJson(state));
            });
            storage.save(rows);
            changes.keySet().forEach(quota::remember);
            players.putAll(changes);
            changes.forEach((root, state) -> {
                if (!state.pending.isEmpty()) dirty.add(root);
            });
        }
    }

    /** Read committed profiles without waiting for journal or mirror I/O. */
    public boolean blocked(String first, String second) {
        if (first.isEmpty() || second.isEmpty()) return false;
        synchronized (players) {
            State a = players.get(first);
            State b = players.get(second);
            return a != null && a.blocks.contains(second) || b != null && b.blocks.contains(first);
        }
    }

    /** Import both sides once. A restart cannot undo a removal or block. */
    public synchronized void importLegacy(List<Friendship> pairs, long now) {
        for (Friendship pair : pairs) {
            if (pair.first() <= 0 || pair.first() >= pair.second()) continue;
            String left;
            String right;
            try {
                left = log.lookup("#" + pair.first()).root();
                right = log.lookup("#" + pair.second()).root();
            } catch (IllegalArgumentException unbound) {
                continue;
            }
            if (left.equals(right) || !quota.fits(Set.of(left, right))) continue;
            State previous = players.get(left);
            if (previous != null && previous.imported.contains(right)) continue;
            Transaction tx = new Transaction();
            State a = tx.edit(left);
            State b = tx.edit(right);
            if (a.friends.size() >= 32 || b.friends.size() >= 32) continue;
            a.imported.add(right);
            b.imported.add(left);
            if (!a.blocks.contains(right) && !b.blocks.contains(left) && !a.friends.containsKey(right)) {
                Pair legacy = new Pair(now, "", "");
                a.friends.put(right, legacy);
                b.friends.put(left, legacy);
            }
            tx.commit();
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
                identity(account, change, "");
                return;
            }
        }
        throw new IllegalStateException("Home revision is ahead of the directory.");
    }

    /** Called only after the authenticated name journal is durable. */
    public synchronized void identity(Profile account, Change change, String method) {
        String root = account.root();
        if (!players.containsKey(root)) return;
        Transaction tx = new Transaction();
        State state = tx.edit(root);
        String action = change.action();
        if (account.deleted()) {
            for (String other : List.copyOf(players.keySet())) {
                State peer = players.get(other);
                if (peer.friends.containsKey(root) || peer.blocks.contains(root) || peer.invited.containsKey(root) || peer.outgoing.containsKey(root)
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
            // Only successful quorum verification reaches a pending decision.
            if (action.equals("pending")) state.recoveryMethod = switch (method) {
                case "friends" -> "TRUSTEES";
                case "password" -> "PASSWORD";
                default -> "UNKNOWN";
            };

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

    /**
     * @param request Bounded, authenticated administrative request.
     * @param now Epoch second at the primary.
     * @return Only clan metadata, recovery decisions or replication health.
     */

    public synchronized Admin.SocialReply administer(Admin.SocialRequest request, long now) {
        require(request.offset() >= 0 && request.limit() >= 1 && request.limit() <= 101, "invalid");
        return switch (request.operation()) {
            case CLANS -> new Admin.SocialReply("OK", players.entrySet().stream()
                    .filter(e -> e.getValue().clan != null && e.getKey().equals(e.getValue().clan.leader))
                    .map(e -> e.getValue().clan).sorted(Comparator.comparingLong(Clan::id))
                    .skip(request.offset()).limit(request.limit()).map(this::describe).toList(), List.of(), List.of());
            case CLAN -> new Admin.SocialReply("OK", List.of(describe(clan(request.id()))), List.of(), List.of());
            case CLEAR_NOTICE, REMOVE_MEMBER, DISBAND -> moderate(request);
            case RECOVERIES -> new Admin.SocialReply("OK", List.of(), players.entrySet().stream()
                    .filter(e -> !e.getValue().decision.isEmpty()).map(e -> recovery(log.profile(e.getKey()), now))
                    .filter(Objects::nonNull).sorted(Comparator.comparingLong(Admin.Recovery::account))
                    .skip(request.offset()).limit(request.limit()).toList(), List.of());
            case RECOVERY -> {
                Admin.Recovery wait = recovery(log.lookup("#" + request.id()), now);
                require(wait != null, "missing");
                yield new Admin.SocialReply("OK", List.of(), List.of(wait), List.of());
            }
            case MIRRORS -> new Admin.SocialReply("OK", List.of(), List.of(), mirrors(request));
            // Cancellation requires an ordered identity change in Directory.
            case CANCEL_RECOVERY -> throw new IllegalArgumentException("invalid");
        };
    }

    /** @param request Website session operation. @param now Hub second. @return Private view or public clans. */

    public synchronized Admin.WebReply web(Admin.WebRequest request, long now) {
        // Only public clan rosters can be read without a player.
        if (request.operation() == Admin.WebOp.CLANS) {
            List<Admin.WebClan> clans = players.entrySet().stream()
                    .filter(e -> e.getValue().clan != null && e.getKey().equals(e.getValue().clan.leader))
                    .map(e -> webClan(e.getValue())).toList();
            return new Admin.WebReply("ok", 0, List.of(), Map.of(), List.of(), clans);
        }

        Profile account = log.lookup("#" + request.account());
        String root = account.root();
        reconcile(root);
        State state = players.getOrDefault(root, new State());
        // A read must not advance the home revision.
        if (request.operation() == Admin.WebOp.HOME) {
            Map<Long, String> friends = new LinkedHashMap<>();
            state.friends.keySet().forEach(peer -> contact(friends, peer, "accepted"));
            state.outgoing.forEach((peer, until) -> {
                // Expired requests no longer authorize acceptance.
                if (until > now) contact(friends, peer, "outgoing");
            });
            state.inbox.items.values().stream().filter(item -> item.kind().equals("invite") && item.expires() > now)
                    .forEach(item -> contact(friends, item.from(), "incoming"));
            List<Long> blocks = state.blocks.stream().map(log::profile).filter(Objects::nonNull).filter(p -> p.id() > 0).map(Profile::id).toList();
            return new Admin.WebReply("ok", account.id(), List.copyOf(account.devices()), friends, blocks,
                    state.clan == null ? List.of() : List.of(webClan(state)));
        }

        limits.take("write", root, request.value(), now, 30);
        Transaction tx = new Transaction();
        State own = tx.edit(root);
        // Clan departure has no peer and uses normal succession.
        if (request.operation() == Admin.WebOp.LEAVE) {
            require(own.clan != null, "missing");
            Clans.leave(tx, root, own.clan);
        } else {
            String peer = log.lookup("#" + request.peer()).root();
            require(!root.equals(peer), "owner");
            String action = switch (request.operation()) {
                case REMOVE -> "revoke";
                case INVITE -> "invite";
                case ACCEPT -> "accept";
                case UNBLOCK -> "unblock";
                default -> throw new IllegalArgumentException("invalid");
            };
            String value = peer;
            // Match the game's invitation lifetime.
            if (action.equals("invite")) value += "," + (now + 7 * 86400);
            else if (action.equals("accept")) {
                Inbox.Message item = own.inbox.items.get("invite" + peer);
                require(item != null, "missing");
                value = item.id();
            }

            String ticket = "web:" + UUID.randomUUID();
            apply(new Command(root, "", action, own.revision + 1, value, ticket), account, own, tx, now);
        }

        tx.commit();
        return new Admin.WebReply("ok", account.id());
    }

    /** Omit unclaimed and remote roots without a numeric player. */

    private void contact(Map<Long, String> friends, String root, String status) {
        Profile player = log.profile(root);
        // An offline portable proof need not have a local profile.
        if (player != null && player.id() > 0 && !player.deleted()) friends.put(player.id(), status);
    }

    /** Keep inboxes, leader keys and notices out of public clan data. */

    private Admin.WebClan webClan(State state) {
        Clan clan = state.clan;
        return new Admin.WebClan(clan.id, clan.name, state.tag, describe(clan).members());
    }

    /**
     * @param id Stable clan id, independent of leadership.
     * @return Current clan.
     */

    private Clan clan(long id) {
        return players.values().stream().map(s -> s.clan).filter(c -> c != null && c.id == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("missing"));
    }

    /**
     * @param clan Active clan.
     * @return Public account ids without home keys, invitations or contact lists.
     */

    private Admin.Clan describe(Clan clan) {
        return new Admin.Clan(clan.id, clan.name, clan.revision, log.lookup(clan.leader).id(),
                clan.members.stream().map(root -> log.lookup(root).id()).toList(), clan.messageId, clan.message);
    }

    /**
     * @param request Reviewed clan revision and selected action.
     * @return Success after updating every affected home.
     */

    private Admin.SocialReply moderate(Admin.SocialRequest request) {
        Clan clan = clan(request.id());
        require(clan.revision == request.revision(), "stale");
        Transaction tx = new Transaction();
        switch (request.operation()) {
            case CLEAR_NOTICE -> Clans.notice(tx, clan, "");
            case DISBAND -> Clans.disband(tx, clan);
            case REMOVE_MEMBER -> {
                // Disbanding a one-member clan requires the explicit operation.
                require(clan.members.size() > 1, "stale");
                Clans.leave(tx, log.lookup("#" + request.member()).root(), clan);
            }
            default -> throw new IllegalArgumentException("invalid");
        }
        tx.commit();
        return new Admin.SocialReply("OK");
    }

    /**
     * @param account Directory entry.
     * @param now Authoritative epoch second.
     * @return Current pending request or most recent veto.
     */

    private Admin.Recovery recovery(Profile account, long now) {
        long ready = account.waitState().ready();
        long blocked = account.waitState().blocked();
        // Neither deleted profiles nor completed waits belong here.
        if (account.deleted() || account.id() <= 0 || ready == 0 && blocked == 0) return null;

        State state = players.get(account.root());
        // An older journal may lack private method metadata.
        String method = state == null ? "UNKNOWN" : state.recoveryMethod;
        int approvals = switch (method) {
            case "TRUSTEES" -> 3;
            case "PASSWORD" -> 0;
            default -> -1;
        };
        // The veto remains inspectable after its protection window expires.
        String status = ready > 0 ? (now >= ready ? "READY" : "WAITING") : "VETOED";
        return new Admin.Recovery(account.id(), account.version(), status, method, approvals,
                ready == 0 ? null : Instant.ofEpochSecond(ready).toString(),
                blocked == 0 ? null : Instant.ofEpochSecond(blocked - RecoveryWait.BLOCK_SECONDS).toString(),
                blocked == 0 ? null : Instant.ofEpochSecond(blocked).toString());
    }

    /**
     * @param request Mirror pagination.
     * @return Counts per destination without addresses or account assignments.
     */

    private List<Admin.Mirror> mirrors(Admin.SocialRequest request) {
        Map<String, Integer> backlog = new TreeMap<>();
        destinations.forEach(endpoint -> backlog.put(endpoint, 0));
        players.values().forEach(state -> state.pending.forEach(endpoint -> backlog.merge(endpoint, 1, Integer::sum)));
        return backlog.entrySet().stream().skip(request.offset()).limit(request.limit()).map(entry -> {
            String endpoint = entry.getKey();
            MirrorHealth stats = health.getOrDefault(endpoint, new MirrorHealth());
            // A retired mirror may still owe deletion acknowledgements.
            String state = !destinations.contains(endpoint) ? "DISABLED" : stats.failures > 0 ? "FAILING"
                    : entry.getValue() > 0 ? "PENDING" : stats.success == null ? "UNKNOWN" : "HEALTHY";
            return new Admin.Mirror(PlayerKeys.hash(endpoint), state, entry.getValue(), stats.attempt, stats.success, stats.failures);
        }).toList();
    }

    /** Process-local outcomes supplement the persistent replication queue. */

    private static final class MirrorHealth {
        String attempt;
        String success;
        int failures;

        /** @param delivered Whether the mirror acknowledged this revision. */

        void record(boolean delivered) {
            attempt = Instant.now().toString();
            // A successful retry clears only this destination's failure streak.
            if (delivered) {
                failures = 0;
                success = attempt;
            } else failures++;
        }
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
                            health.computeIfAbsent(job.target(), ignored -> new MirrorHealth()).record(true);
                            State latest = players.get(root);
                            if (latest.revision != job.revision()) continue;
                            State ack = json.fromJson(json.toJson(latest), State.class);
                            ack.pending.remove(job.target());
                            storage.save(Map.of(root, json.toJson(ack)));
                            players.put(root, ack);
                            if (ack.pending.isEmpty()) dirty.remove(root);
                        }
                    } catch (IOException | RuntimeException e) {
                        synchronized (this) {
                            health.computeIfAbsent(job.target(), ignored -> new MirrorHealth()).record(false);
                        }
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
        if (request.startsWith("lookup:")) {
            Profile account = log.lookup(request.substring(7));
            State local = players.get(account.root());
            if (local != null && !local.recovery.backup.isEmpty()) limits.backup(account.root(), now);
            return info(account, now);
        }
        if (request.startsWith("publish:")) {
            String root = Relocation.publish(request.substring(8), mirrors, storage, id -> foreign(id, now));
            quota.remember(root);
            return "ok";
        }
        if (request.equals("features")) return "4," + key.publicKey() + "," + now;
        if (request.startsWith("move:")) {
            Relocation.Route route = Relocation.read(request.substring(5));
            Profile account = log.lookup(route.root());
            require(key.publicKey().equals(route.hub()) && account.devices().contains(route.device())
                    && (address.isEmpty() || address.equals(route.address())), "owner");
            limits.write(route.root(), now);
            Transaction tx = new Transaction();
            State own = tx.edit(route.root());
            require(own.revision < route.version() && account.waitState().candidate().isEmpty(), "stale");
            own.revision = route.version() - 1;
            own.visible = false;
            tx.commit();
            presence.poll(route.root(), false, now);
            return info(account, now);
        }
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
            String root = Replication.receive(request, authorities, address, mirrors, storage, id -> foreign(id, now));
            quota.remember(root);
            return "ok";
        }
        if (request.startsWith("copy:")) {
            String copy = mirrors.getOrDefault(request.substring(5), "missing");
            if (copy.startsWith("openrac-mirror-v1|")) {
                Replication.Image image = Replication.read(copy);
                if (!image.backup().isEmpty()) limits.backup(image.root(), now);
            }
            return copy;
        }
        String[] f = request.split("\\|", -1);
        require(f.length >= 2 && PlayerKeys.valid(f[1]), "invalid");
        if (f.length == 7 && f[3].equals("visit"))
            return Relocation.visit(Command.parse(request, f), log, players, mirrors, presence, now);
        Profile account = log.lookup(f[1]);
        reconcile(account.root());
        State state = players.getOrDefault(account.root(), new State());
        if (f[0].equals("openrac-recovery-v1") || f[0].equals("openrac-finish-v1")) {
            boolean begin = f[0].equals("openrac-recovery-v1");
            String candidate = begin ? state.recovery.verify(f, account, state, log, now) : Recovery.finish(f, account, now);
            limits.write(account.root(), now);
            journal.accept(begin ? "pending" : "replace", candidate);
            return info(log.profile(account.root()), now);
        }
        Command command = Command.parse(request, f);
        require(account.devices().contains(command.author), "owner");
        if (command.action.equals("receipt")) limits.write(command.root, now);
        if (command.action.equals("rank") || command.action.equals("receipt"))
            return PlayerIndex.request(command, account.id(), now);
        if (Set.of("details", "proof", "pulse").contains(command.action)) {
            require(Math.abs(now - command.version) <= 90, "expired");
            if (command.action.equals("pulse")) {
                limits.write(command.root, now);
                presence.pulse(command.root, state.visible, now, command.value);
                return view(state, now);
            }
            if (command.action.equals("proof")) {
                Pair pair = state.friends.get(command.value);
                require(pair != null && !pair.invite.isEmpty(), "missing");
                return json.toJson(new Pair(pair.since, pair.invite, pair.accept, certificate(pair.inviter, pair.invite),
                        certificate(pair.recipient, pair.accept)));
            }
            require(command.value.matches("[0-9a-f]{32}"), "invalid");
            Map<String, Presence.Activity> activity = new LinkedHashMap<>();
            Map<String, String> proofs = new LinkedHashMap<>();
            state.friends.forEach((id, pair) -> {
                activity.put(id, mutual(command.root, id) ? presence.get(id, now) : Presence.offline());
                proofs.put(id, pair.invite.isEmpty() ? "legacy" : PlayerKeys.hash(pair.invite));
            });
            List<Person> sent = state.outgoing.entrySet().stream().filter(e -> e.getValue() > now)
                    .map(e -> person(e.getKey(), 0, now)).toList();
            return json.toJson(new Details(state.revision, sent, account.devices(), activity, proofs, state.tag, state.carried));
        }
        if (command.action.equals("poll") || command.action.equals("read") || command.action.equals("fetch")) {
            require(Math.abs(now - command.version) <= 90 && command.value.matches("[0-9a-f]{32}"), "expired");
            if (command.action.equals("fetch")) return json.toJson(state.blob);
            if (command.action.equals("poll")) presence.poll(command.root, state.visible, now);
            return view(state, now);
        }
        limits.write(command.root, now);
        if (command.version != state.revision + 1) {
            if (!command.action.equals("visible"))
                Log.debug("home stale account=" + account.id() + " revision=" + state.revision);
            throw new IllegalArgumentException("stale");
        }
        Transaction tx = new Transaction();
        State own = tx.edit(account.root());
        apply(command, account, own, tx, now);
        if (Set.of("profile", "blob", "clear", "backup").contains(command.action))
            HomeQuota.profile(own.profile, own.blob.signed(), own.recovery.backup);
        tx.commit();
        if (!own.visible) presence.poll(account.root(), false, now);
        if (!command.action.equals("visible"))
            Log.debug("home commit action=" + command.action + " account=" + account.id() + " revision=" + own.revision);
        return view(own, now);
    }

    private void foreign(String root, long now) {
        limits.write(root, now);
        quota.foreign(root);
    }

    private String certificate(String saved, String signed) {
        return saved == null || saved.isEmpty() ? log.certificate(signed.split("\\|", -1)[2]) : saved;
    }

    /** Validate the public name and ordered home endpoints before applying server policy. */
    static List<String> profileHomes(String value, String display) {
        String[] data = value.split(";", -1);
        require(data.length == 2 && data[0].equals(HexFormat.of().formatHex(display.getBytes(StandardCharsets.US_ASCII))), "owner");
        List<String> homes = List.of(data[1].split(",", -1));
        require(homes.size() <= 3 && new HashSet<>(homes).size() == homes.size(), "quota");
        for (String endpoint : homes) validateEndpoint(endpoint);
        return homes;
    }

    private void apply(Command c, Profile account, State own, Transaction tx, long now) {
        require(c.action.equals("pair") || c.signed.length() <= 4096, "quota");
        switch (c.action) {
            case "pair" -> Relocation.restore(c, own, now);
            case "profile" -> {
                List<String> homes = profileHomes(c.value, account.display());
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
                String approval = item.kind().equals("invite") ? own.approval.remove(item.from()) : null;
                if (item.kind().equals("invite")) tx.edit(item.from()).outgoing.remove(c.root);
                if (c.action.equals("dismiss")) return;
                State other = tx.edit(item.from());
                require(!own.blocks.contains(item.from()) && !other.blocks.contains(c.root), "owner");
                if (item.kind().equals("clanInvite")) {
                    require(account.id() > 0 && other.clan != null && other.clan.leader.equals(item.from()), "owner");
                    Clans.join(tx, c.root, own, other, item.text());
                } else {
                    require(item.kind().equals("invite") && !own.friends.containsKey(item.from()), "invalid");
                    require(own.friends.size() < 32 && other.friends.size() < 32, "quota");
                    // Website consent grants local friendship without portable device signatures.
                    Pair pair = c.author.isEmpty() || item.signed().startsWith("web:") ? new Pair(now, "", "")
                            : new Pair(now, item.signed(), c.signed, certificate(approval, item.signed()), log.certificate(c.author));
                    own.outgoing.remove(item.from());
                    other.approval.remove(c.root);
                    own.friends.put(item.from(), pair);
                    other.friends.put(c.root, pair);
                    other.inbox.items.remove("invite" + c.root);
                }
            }
            case "revoke", "block", "unblock" -> {
                require(PlayerKeys.valid(c.value) && !c.value.equals(c.root), "owner");
                if (c.action.equals("unblock")) {
                    require(own.blocks.remove(c.value), "missing");
                    return;
                }
                if (own.carried.containsKey(c.value) && !mutual(c.root, c.value)) {
                    unfriend(own, c.value);
                    if (c.action.equals("block")) require(own.blocks.size() < 64 && own.blocks.add(c.value), "quota");
                    return;
                }
                if (c.action.equals("block") && log.profile(c.value) == null) {
                    require(own.blocks.size() < 64 && own.blocks.add(c.value), "quota");
                    return;
                }
                Profile target = log.lookup(c.value);
                require(!target.root().equals(c.root), "owner");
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
                    require(own.blocks.size() < 64, "quota");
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
        tx.invite(own);
        String text = "";
        if (join) {
            require(own.friends.containsKey(peer) && mutual(c.root, peer), "owner");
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
        if (c.action.equals("invite")) {
            own.outgoing.values().removeIf(expires -> expires <= now);
            require(own.outgoing.size() < Inbox.LIMIT, "quota");
            own.outgoing.put(peer, Long.parseLong(data[1]));
            target.approval.keySet().removeIf(id -> !target.inbox.items.containsKey("invite" + id)
                    || target.inbox.items.get("invite" + id).expires() <= now);
            // Only device invitations carry a delegation certificate.
            if (!c.author.isEmpty()) target.approval.put(c.root, log.certificate(c.author));
        }
        target.inbox.send(c, text, now, Long.parseLong(data[1]));
    }

    private static void unlink(State state, String root) {
        state.inbox.remove(root);
        state.invited.remove(root);
        unfriend(state, root);
    }

    private static void unfriend(State state, String root) {
        state.inbox.items.remove("invite" + root);
        state.inbox.items.remove("join" + root);
        state.outgoing.remove(root);
        state.approval.remove(root);
        state.friends.remove(root);
        state.carried.remove(root);
        if (state.recovery.trustees.contains(root)) {
            state.recovery.trustees = List.of();
            state.recovery.policy = state.revision + 1;
        }
    }

    /** Public identity and recovery status returned by account lookup. */

    record Info(String root, String name, long id, long version, long revision, long policy, String candidate, long ready, long blocked,
                long recovered, String backup, String hub, long now, String profile, int features) {}

    private String info(Profile p, long now) {
        reconcile(p.root());
        State s = players.getOrDefault(p.root(), new State());
        return json.toJson(new Info(p.root(), p.display(), p.id(), p.version(), s.revision, s.recovery.policy,
                p.waitState().candidate(), p.waitState().ready(), p.waitState().blocked(), p.recovered(),
                s.recovery.backup, key.publicKey(), now, s.profile, com.openrac.hub.indexer.Ingest.current() == null ? 5 : 7));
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

    private boolean mutual(String me, String peer) {
        State other = players.get(peer);
        return other != null && other.friends.containsKey(me) && !other.blocks.contains(me);
    }

    private Person person(String root, long since, long now) {
        if (log.profile(root) == null)
            return new Person(root, (since == 0 ? "Guest #" : "Key #") + root.substring(0, 4), 0, since, false);
        Profile p = log.lookup(root);
        return new Person(root, p.display(), p.id(), since, since > 0 && presence.online(root, now));
    }

    private String view(State state, long now) {
        List<Person> friends = new ArrayList<>();
        state.friends.forEach((id, pair) -> {
            Person p = person(id, pair.since, now);
            friends.add(state.carried.containsKey(id) ? new Person(id, p.name, p.id, p.since, false) : p);
        });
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
