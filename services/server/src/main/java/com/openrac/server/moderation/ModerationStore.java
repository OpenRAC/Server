package com.openrac.server.moderation;

import com.google.gson.Gson;

import com.openrac.api.Api;
import com.openrac.api.GameReports;
import com.openrac.fairplay.Trust;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.GameModeration.Action;
import com.openrac.net.packets.model.IpPrefix;
import com.openrac.net.packets.model.Roles;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Server-local policy. Only verified keys can hold a grant. Never send a subject digest to players. */

public final class ModerationStore {
    static final Gson json = new Gson();
    public static final long FOREVER = Long.MAX_VALUE;
    static final int KICK = Action.KICK.ordinal();
    static final int CHAT = Action.CHAT.ordinal();
    static final int VOICE = Action.VOICE.ordinal();
    static final int KEY = Action.KEY.ordinal();
    static final int DEVICE = Action.DEVICE.ordinal();
    static final int NETWORK = Action.NETWORK.ordinal();
    static final int REPORT = Action.REPORT.ordinal();
    static final int GRANT = Action.GRANT.ordinal();
    static final int REVOKE = Action.REVOKE.ordinal();
    static final int RENAME = Action.RENAME.ordinal();
    static final int TEAM = Action.TEAM.ordinal();
    static final int IP = Action.IP.ordinal();
    private static final String guestPrefix = "s:" + java.util.UUID.randomUUID() + "/";
    public static final ModerationStore local = new ModerationStore(
            Path.of(Environment.getString("MODERATION_DIR", "data/moderation")),
            Environment.getString("SERVER_OWNER_KEY", ""), Environment.getString("APPEAL_URL", ""));
    private final Path directory;
    private final String owner;
    final String appeal;
    private volatile State state;
    private volatile GameReports shared;
    private volatile List<Rule> feeds = List.of();

    /** The original name binds a rename order only until the player picks a new name. */

    public record Rule(int id, int kind, String subject, String key, String player, String author, String reason, long until, String appeal) {
        boolean ban() {
            return kind != CHAT && kind != VOICE;
        }
    }

    /** Reports keep only the selected evidence. Voting never creates a rule. */

    record Source(int observer, int subject, int generation, int slot) {}

    /** A submitted case with verified chat and observations. */
    record Case(int id, String group, String from, String to, String reporter, String player, int reason,
                String note, long time, List<Admin.Evidence> chat, String states, Source source, List<Integer> traffic, boolean share) {}

    /** Local match history and accepted or dismissed reports. */
    record Record(int matches, int losses, int confirmed, int upheld, int dismissed, long registered, long ageDays, long flags) {
        static final Record empty = new Record(0, 0, 0, 0, 0, 0, 0, 0);

        static long age(long registered) {
            return registered <= 0 ? 0 : Math.max(0, System.currentTimeMillis() / 1000 - registered) / 86400;
        }

        Trust trust() {
            return new Trust(matches, losses, flags, confirmed, upheld, dismissed, age(registered));
        }

        Record history(int matches, int losses, int confirmed, int upheld, int dismissed) {
            return new Record(matches, losses, confirmed, upheld, dismissed, registered, age(registered), flags);
        }
    }

    /** Queue observations so writing the policy never blocks the packet loop. */
    private final Map<String, Long> observations = new java.util.concurrent.ConcurrentHashMap<>();

    /** Keep the verified creation time or, for older certificates, first sight here. */
    public void registered(String root, long created) {
        String id = "k:" + root;
        Record old = score(id);
        long start = created > 0 ? created : old.registered > 0 ? old.registered : System.currentTimeMillis() / 1000;
        if (old.registered == start && old.ageDays == Record.age(start)) return;
        update(null, state -> {
            Record value = score(id);
            state.scores.put(id, new Record(value.matches, value.losses, value.confirmed, value.upheld, value.dismissed,
                    start, Record.age(start), value.flags));
        });
    }

    /** Persist only a count. Unreviewed observations never change a verdict. */
    public void flag(String root) {
        if (PlayerKeys.valid(root)) observations.merge("k:" + root, 1L, Long::sum);
    }

    /** Save a batch together and retain it for retry on disk errors. */
    public synchronized void flushFlags() {
        if (observations.isEmpty()) return;
        Map<String, Long> batch = Map.copyOf(observations);
        if (update(null, copy -> batch.forEach((id, count) -> {
            Record value = score(id);
            copy.scores.put(id, new Record(value.matches, value.losses, value.confirmed, value.upheld, value.dismissed,
                    value.registered, Record.age(value.registered), value.flags + count));
        }))) batch.forEach((id, count) -> observations.compute(id, (key, total) -> total.equals(count) ? null : total - count));
    }

    /** One operator decision for the local audit log. */
    record Audit(long time, String actor, String name, String action, String target, int minutes, String reason) {}


    /** The complete policy snapshot saved by each update. */
    private static final class State {
        int next = 1;
        Set<String> grants = new HashSet<>();
        List<Rule> rules = new ArrayList<>();
        Map<String, Record> scores = new HashMap<>();
        List<Case> pending = new ArrayList<>();
        Map<String, Long> groups = new HashMap<>();

        State() {}

        State(State current) {
            next = current.next;
            grants.addAll(current.grants);
            rules.addAll(current.rules);
            scores.putAll(current.scores);
            pending.addAll(current.pending);
            groups.putAll(current.groups);
        }
    }

    ModerationStore(Path directory, String owner, String appeal) {
        this.directory = directory;
        this.owner = owner;
        this.appeal = Sanctions.url(appeal);
        Path policy = directory.resolve("policy.json");
        if (!owner.isEmpty() && !PlayerKeys.valid(owner)) throw new IllegalArgumentException("Invalid SERVER_OWNER_KEY");
        try {
            state = Files.exists(policy) ? java.util.Objects.requireNonNull(json.fromJson(Files.readString(policy), State.class)) : new State();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Only publish the new snapshot after its replacement and audit have reached disk. */

    private synchronized boolean update(Audit audit, Consumer<State> change) {
        try {
            Files.createDirectories(directory);
            State copy = new State(state);
            long now = System.currentTimeMillis();
            copy.rules.removeIf(r -> r.until <= now || r.subject.startsWith("s:") && !r.subject.startsWith(guestPrefix));
            copy.groups.values().removeIf(t -> t <= now);
            if (change != null) {
                change.accept(copy);
                Files.writeString(directory.resolve("policy.tmp"), json.toJson(copy));
            }
            if (audit != null) Files.writeString(directory.resolve("actions.jsonl"), json.toJson(audit) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (change != null) {
                Files.move(directory.resolve("policy.tmp"), directory.resolve("policy.json"),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                state = copy;
            }
            return true;
        } catch (IOException error) {
            Log.warning("Could not commit moderation policy.");
            return false;
        }
    }

    static String identity(Session session) {
        if (!session.getPlayerKey().isEmpty()) return "k:" + session.getPlayerKey();
        if (session.getAccountId() > 0) return "a:" + session.getAccountId();
        if (!session.getInstallId().isEmpty()) return "d:" + session.getInstallId();
        return guestPrefix + session.getId();
    }

    static Audit entry(Session actor, String op, String target, int minutes, String reason) {
        return new Audit(System.currentTimeMillis(), identity(actor), actor.getName(), op, target, minutes, reason);
    }

    boolean log(Audit audit) {
        return update(audit, null);
    }

    Roles role(String key, Roles managed) {
        if (key.isEmpty() || managed == Roles.OWNER) return managed;
        if (key.equals(owner)) return Roles.OWNER;
        return state.grants.contains(key) ? Roles.ADMIN : managed;
    }

    boolean grant(Audit audit, String key, boolean grant) {
        if (!PlayerKeys.valid(key) || key.equals(owner)) return false;
        return update(audit, s -> {
            if (grant) s.grants.add(key);
            else s.grants.remove(key);
        });
    }

    static String address(SocketAddress peer, boolean exact) {
        if (!(peer instanceof InetSocketAddress socket) || socket.getAddress() == null) return "";
        byte[] bytes = socket.getAddress().getAddress();
        if (exact && bytes.length != 4) return "";
        return "ip:" + PlayerKeys.hash(IpPrefix.network(bytes, bytes.length == 4 ? exact ? 32 : 24 : 64));
    }

    static String subject(Session target, int kind) {
        return switch (Action.values()[kind]) {
            case NETWORK, IP -> address(target.getChannel().remoteAddress(), kind == IP);
            case DEVICE -> target.getInstallId().isEmpty() ? "" : "d:" + target.getInstallId();
            default -> identity(target);
        };
    }

    static long deadline(int minutes) {
        return minutes == 0 ? FOREVER : System.currentTimeMillis() + 60_000L * minutes;
    }

    boolean add(Audit audit, int kind, Session target) {
        String subject = subject(target, kind);
        if (subject.isEmpty() || state.rules.size() >= 4096 && rules().size() >= 4096) return false;
        return update(audit, s -> {
            s.rules.removeIf(rule -> rule.kind == kind && rule.subject.equals(subject));
            s.rules.add(new Rule(s.next++, kind, subject, target.getPlayerKey(), target.getName(), audit.name,
                    audit.reason, deadline(audit.minutes), appeal));
        });
    }

    boolean edit(Audit audit, int id, boolean lift) {
        Rule old = rules().stream().filter(r -> r.id == id).findFirst().orElse(null);
        if (old == null) return false;
        return update(audit, s -> {
            s.rules.remove(old);
            if (!lift) s.rules.add(new Rule(id, old.kind, old.subject, old.key, old.player, audit.name,
                    audit.reason, deadline(audit.minutes), appeal));
        });
    }

    List<Rule> rules() {
        long now = System.currentTimeMillis();
        return state.rules.stream().filter(r -> r.until > now).toList();
    }

    void feeds(List<Rule> rules) {
        feeds = List.copyOf(rules);
    }

    List<Rule> matching(long account, String key, String device, String name, SocketAddress peer, int session) {
        State current = state;
        if (current.rules.isEmpty() && feeds.isEmpty()) return List.of();
        Set<String> subjects = new HashSet<>();
        if (!key.isEmpty()) subjects.add("k:" + key);
        if (!device.isEmpty()) subjects.add("d:" + device);
        if (account > 0) subjects.add("a:" + account);
        if (session > 0) subjects.add(guestPrefix + session);
        subjects.add(address(peer, true));
        subjects.add(address(peer, false));
        subjects.remove("");
        long now = System.currentTimeMillis();
        return java.util.stream.Stream.concat(current.rules.stream(), feeds.stream())
                .filter(r -> r.until > now && subjects.contains(r.subject)
                        && (r.kind != RENAME || baseName(r.player, key).equalsIgnoreCase(baseName(name, key)))).toList();
    }

    private static String baseName(String name, String key) {
        if (key.length() < 4 || !name.endsWith(" #" + key.substring(0, 4).toUpperCase(java.util.Locale.ROOT))) return name;
        return name.substring(0, name.length() - 6);
    }

    /** Only the combined server has a local API database. */
    public void attach(Api api) {
        String scope = Admin.scope(Constants.REGION.name(), Constants.SERVER_NAME, Constants.PORT);
        shared = api.gameReports(scope, (row, reviewer, accepted) -> {
            Audit audit = new Audit(System.currentTimeMillis(), reviewer, "Operator", "REVIEW", row.id(), 0,
                    accepted ? "Accepted" : "Dismissed");
            scoreReview(audit, regional(row), accepted);
        });
    }

    /** Stop using the database before the API shuts down. */
    public void detach() {
        shared = null;
    }

    private static Case regional(GameReports.Pending row) {
        GameReports.Detail detail = row.detail();
        Source source = new Source(row.observer(), row.subject(), detail.generation(), detail.slot());
        return new Case(row.number(), row.id(), detail.from(), detail.to(), detail.reporter(), detail.player(),
                detail.category(), detail.note(), row.issued(), row.chat(), detail.states(), source, detail.traffic(), detail.share());
    }

    List<Case> pending() {
        GameReports queue = shared;
        return queue == null ? List.copyOf(state.pending) : queue.pending().stream().map(ModerationStore::regional).toList();
    }

    Record score(String key) {
        return state.scores.getOrDefault(key, Record.empty);
    }

    /**
     * @param key Verified player root or an empty guest key.
     * @return Whether the player still needs to complete games to use free text.
     */

    public boolean quickOnly(String key) {
        return !key.isEmpty() && score("k:" + key).matches < Environment.getInt("QUICK_CHAT_MATCHES", 3);
    }

    /** @param key Verified account root.
     * @return Whether local reviews still allow the hub's trust decision.
     */

    public boolean reviewAllows(String key) {
        return key.isEmpty() || score("k:" + key).trust().score() >= 50;
    }

    /**
     * @param key Verified player root.
     * @return Whether the local history qualifies for trusted games.
     */

    public boolean trusted(String key) {
        return !key.isEmpty() && !quickOnly(key) && score("k:" + key).trust().score() >= Math.max(50, com.openrac.server.Constants.TRUSTED_MIN_SCORE);
    }

    /** Only Quick Match uses this preference. Guest accounts have no key age. */
    public boolean prefersSimilar(Session player, long now) {
        String key = player.getPlayerKey();
        if (key.isEmpty()) return false;
        Record history = score("k:" + key);
        return history.registered > 0 && now - history.registered < 86400 || history.trust().score() < 50
                || com.openrac.server.hub.HubController.lowTrust(player.getAccountId());
    }

    /**
     * Credits one game per key regardless of split-screen seats.
     * @param players Verified players present from start to finish.
     * @param losses Hosts who forfeited in the final minute.
     */

    public void completed(Set<String> players, Set<String> losses) {
        if (players.isEmpty() && losses.isEmpty()) return;
        update(null, s -> {
            Set<String> affected = new HashSet<>(players);
            affected.addAll(losses);
            for (String key : affected) {
                Record old = score(key);
                s.scores.put(key, old.history(old.matches + (players.contains(key) && !losses.contains(key) ? 1 : 0), old.losses + (losses.contains(key) ? 1 : 0),
                        old.confirmed, old.upheld, old.dismissed));
            }
        });
    }

    boolean submit(Case report, Session actor, Session player) {
        return submit(report, actor.getAccountId(), player);
    }

    /** Queue an integrity outlier for review without changing access or trust. */
    public void flagHost(Session host) {
        if (host.getPlayerKey().isEmpty() || host.getParty() == null) return;
        String target = identity(host);
        String group = "integrity/" + host.getParty().reportGroup() + "/" + target;
        String note = "The host's game data differed from the majority.";
        Case flag = new Case(0, group, "server", target, "Server", host.getName(),
                com.openrac.net.packets.model.GameModeration.Reason.CHEATING.ordinal(), note, System.currentTimeMillis(),
                List.of(), "", new Source(0, host.getId(), 0, 255), List.of(), false);
        try {
            if (submit(flag, 0, host)) return;
        } catch (RuntimeException error) {
            Log.warning("Integrity review queue unavailable.");
        }
        // Keep the key in the local audit on overflow.
        log(new Audit(flag.time, flag.from, flag.reporter, "INTEGRITY_REVIEW", target, 0, note));
    }

    private boolean submit(Case report, long reporter, Session player) {
        GameReports queue = shared;
        if (queue == null) return submit(report);
        GameReports.Detail detail = new GameReports.Detail(report.from, report.to, report.reporter, report.player,
                report.reason, report.note, report.states, report.source.generation, report.source.slot, report.traffic, report.share);
        String room = player.getParty() == null ? "" : player.getParty().getCode();
        String reason = com.openrac.net.packets.model.GameModeration.Reason.values()[report.reason].name();
        if (!report.note.isBlank()) reason += " · " + report.note;
        return queue.submit(report.group, reporter, player.getAccountId(), report.source.observer, report.source.subject,
                room, reason, report.time, report.chat, detail);
    }

    synchronized boolean submit(Case report) {
        if (state.pending.size() >= 256 || state.groups.getOrDefault(report.group, 0L) > report.time) return false;
        return update(null, s -> {
            s.groups.put(report.group, report.time + 86_400_000);
            s.pending.add(new Case(s.next++, report.group, report.from, report.to, report.reporter, report.player, report.reason,
                    report.note, report.time, report.chat, report.states, report.source, report.traffic, report.share));
        });
    }

    boolean review(Session actor, Audit audit, int id, boolean accept) {
        GameReports queue = shared;
        return queue == null ? review(audit, id, accept) : queue.review(id, actor.getAccountId(), identity(actor), accept);
    }

    synchronized boolean review(Audit audit, int id, boolean accept) {
        Case report = state.pending.stream().filter(c -> c.id == id).findFirst().orElse(null);
        if (report == null || audit.actor.equals(report.from) || audit.actor.equals(report.to)) return false;
        return scoreReview(audit, report, accept);
    }

    private boolean scoreReview(Audit audit, Case report, boolean accept) {
        return update(audit, s -> {
            s.pending.remove(report);
            Record reporter = score(report.from);
            s.scores.put(report.from, reporter.history(reporter.matches, reporter.losses, reporter.confirmed,
                    reporter.upheld + (accept ? 1 : 0), reporter.dismissed + (accept ? 0 : 1)));
            if (accept) {
                Record target = score(report.to);
                s.scores.put(report.to, target.history(target.matches, target.losses, target.confirmed + 1, target.upheld, target.dismissed));
            }
        });
    }
}
