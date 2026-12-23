package com.openrac.net.packets.model;

import com.openrac.identity.PlayerKeys;
import com.openrac.net.MenuSchema;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Versioned, private messages exchanged over authenticated service links. */

public final class Admin {
    public static final int READY_REMOVE_NAME = 1;
    public static final int READY_SOCIAL_ADDRESS = 2;
    public static final int TELEMETRY_V1 = 1;
    public static final int ACTIONS = 2;
    public static final int GAME_ACTIONS = 4;
    public static final int TRUST_SCORES = 8;
    public static final int UI_DESCRIPTIONS = 16;
    public static final int MENU_BYTES = 4 << 20;
    public static final int MAX_MENUS = 16;
    public static final long SCORE_LIFETIME_MS = 30_000;
    public static final String DOMAIN = "openrac-admin-v1:";
    public static final int GAME_ACTION_BYTES = 16 << 10;
    public static final int REPORT_BYTES = 1 << 20;
    public static final int SNAPSHOT_BYTES = 40 << 20;

    /** The ordinal is the ADMIN opcode. */

    public enum Op {
        BEGIN, CHALLENGE, PROOF, READY, SNAPSHOT, COMMAND, RESPONSE, REPORT, APPLY, ACK, DIRECTORY, GAME, SOCIAL, MENUS, WEB, REMOVE_NAME
    }

    /** Both account and spelling must still match the operator's selection. */
    public record RemoveName(long account, String name, String reason) {}

    /** The authenticated API can request only these player operations. */

    public enum WebOp {
        CHECK, REGISTER, RENAME, DELETE, PASSWORD, START, POLL, HOME, CLANS, INVITE, ACCEPT, REMOVE, UNBLOCK, LEAVE, SIGNED_IN, RETAIN
    }

    /** The API supplies the authenticated account, never a browser-selected actor. */

    public record WebRequest(WebOp operation, long account, long peer, String value, String proof) {}

    /** Public clan membership independent of any player's private inbox. */

    public record WebClan(long id, String name, String tag, List<Long> members) {}

    /** The only private fields permitted on this link belong to the caller. */

    public record WebReply(String result, long account, List<String> devices, Map<Long, String> friends, List<Long> blocks, List<WebClan> clans) {
        /** @param result Status. @param account Affected account or zero. */

        public WebReply(String result, long account) {
            this(result, account, List.of(), Map.of(), List.of(), List.of());
        }
    }

    /** One public menu file or its validation failure. */

    public record Menu(String family, String source, String validation, int revision, String json) {}

    /** Bound to the registration channel rather than the reported server name. */

    public record Menus(List<Menu> items, boolean truncated) {}

    /** A stale registration number cannot select another hub lifetime. */

    public record MenuRequest(String boot, int server) {}

    /** Social requests are available only to an authenticated API. */

    public enum SocialOp {
        CLANS, CLAN, CLEAR_NOTICE, REMOVE_MEMBER, DISBAND, RECOVERIES, RECOVERY, CANCEL_RECOVERY, MIRRORS
    }

    /** Each write names the exact revision reviewed by the operator. */

    public record SocialRequest(SocialOp operation, long id, long revision, long member, int offset, int limit) {}

    /** Public account numbers only. Private invitations stay at the home. */

    public record Clan(long id, String name, long revision, long leader, List<Long> members, int noticeRevision, String notice) {}

    /** An approval count never reveals which friends are trustees. */

    public record Recovery(long account, long revision, String state, String method, int approvals, String readyAt, String vetoedAt, String blockedUntil) {}

    /** Mirror identifiers are stable digests of configured destinations. */

    public record Mirror(String id, String state, int pending, String lastAttempt, String lastSuccess, int failures) {}

    /** Exactly one collection is populated for a successful read. */

    public record SocialReply(String result, List<Clan> clans, List<Recovery> recoveries, List<Mirror> mirrors) {
        /** @param result Mutation outcome or safe error code. */

        public SocialReply(String result) {
            this(result, List.of(), List.of(), List.of());
        }
    }

    /** Operations the hub can forward to a participating server. */

    public enum Action {
        KICK, CLOSE, NOTICE, DRAIN, POLICY, GAME_RESULT, TRUST
    }

    /** Actions requested by players through a managed region. */

    public enum Operation {
        KICK, MUTE_CHAT, MUTE_VOICE, BAN_KEY, BAN_DEVICE, BAN_PREFIX, REPORT, GRANT, REVOKE, LOCAL_AUDIT
    }

    /** An explicit account role on one authenticated region. */

    public record Grant(String scope, long account, Roles role, long expires) {
        /** An existing region-specific grant has no deadline. */

        public Grant(String scope, long account, Roles role) {
            this(scope, account, role, 0);
        }
    }

    /** A recipient-bound record retained for a moderation report. */

    public record Evidence(long id, long time, String digest, String record) {}

    /** A region decision awaiting authorization and audit. */

    public record GameAction(String id, Operation operation, long actor, int session, Roles role, long target, int member,
                             Roles targetRole, String subject, String room, int duration, String reason, List<Evidence> evidence, String decision) {}

    /** An action with the registration and scope assigned by the hub. */

    public record Submission(int server, String scope, GameAction action) {}

    /** A stable region identity independent of registration order. Only authenticated regions get grants. */
    public static String scope(Server server) {
        return scope(server.region(), server.name(), server.port());
    }

    /** @return The same authority for a local region and its hub registration. */
    public static String scope(String region, String name, int port) {
        return PlayerKeys.hash(region + "/" + name + "/" + port);
    }

    /** Event names shared by reports, history and subscriptions. */

    public enum Kind {
        ROOM, JOIN, LEAVE, REFUSAL, MOD_REFUSAL, INTEGRITY, HOST_MIGRATION, OFFLINE_CONVERSION, DISCONNECT, CRASH, ADMIN_ACTION, SUSPICIOUS
    }

    /** Server-assigned identities distinguish guests from hub accounts. */

    public record Member(int session, long account, String name, String ip, String playerKey, String version, String build, DiscRegion disc, String modSet,
                         String room, long since, long roomSince, int rtt, int jitter, boolean udp, long udpSends, long tcpFallback, long sends, long received,
                         Map<String, Long> drops, String integrity, long voice, long chat, long pings, boolean away) {}

    /** A party's public settings and current host session. */

    public record Room(String code, String game, int map, int mode, int host, int generation, MatchState state, int capacity, String description,
                       String advert, long since) {}

    /** One occupant at any point during a match. */

    public record Participant(long account, String name) {}

    /** Match boundaries are captured even when both occur between heartbeats. */

    public record Completed(String game, int map, int mode, long durationMillis, List<Participant> players) {}

    /** A reason count, never a chat body, voice frame or client credential. */

    public record Event(Kind type, String room, long account, int session, String reason, String channel, long count, int round,
                        long time, Completed match, com.openrac.fairplay.Evidence evidence, UUID resultId) {
        /** Observations outside a tracked match have no result reference. */

        public Event(Kind type, String room, long account, int session, String reason, String channel, long count, int round, long time, Completed match,
                     com.openrac.fairplay.Evidence evidence) {
            this(type, room, account, session, reason, channel, count, round, time, match, evidence, null);
        }

        /** A completed game without an observation attachment. */


        public Event(Kind type, String room, long account, int session, String reason, String channel, long count, int round, long time, Completed match) {
            this(type, room, account, session, reason, channel, count, round, time, match, null);
        }

        /**
         * @param type Event category.
         * @param room Local party code.
         * @param account Account or zero.
         * @param session Local session.
         * @param reason Decoded outcome.
         * @param channel Affected subsystem.
         * @param count Interval multiplicity.
         * @param round Integrity round, zero elsewhere.
         * @param time Wall clock milliseconds.
         */

        public Event(Kind type, String room, long account, int session, String reason, String channel, long count, int round, long time) {
            this(type, room, account, session, reason, channel, count, round, time, null);
        }
    }

    /** One region heartbeat, with cumulative per-session counters and interval events. */

    public record Report(long uptime, double load, boolean draining, List<Member> sessions, List<Room> rooms, List<Event> events, List<Event> flags) {
        /** Creates a heartbeat from a region without fair-play attachments. */

        public Report(long uptime, double load, boolean draining, List<Member> sessions, List<Room> rooms, List<Event> events) {
            this(uptime, load, draining, sessions, rooms, events, List.of());
        }

        // V1 peers omit the separate list and ignore it on receipt.
        public Report {
            if (flags == null) flags = List.of();
        }
    }

    /** Registration data comes from the hub, independent of self-reported traffic. */

    public record Server(int id, String name, String region, String host, int port, String version, int capabilities, boolean official, int players,
                         int rooms, long lastReport, Report report) {}

    /** The hub numbers events across reports and server reconnects. */

    public record Entry(long sequence, int server, Event event) {}

    /** The cursor belongs to one hub lifetime. */

    public record Snapshot(String boot, List<Server> servers, List<Member> logins, List<Entry> events, List<Submission> actions) {
        /** Creates a snapshot without pending game actions. */

        public Snapshot(String boot, List<Server> servers, List<Member> logins, List<Entry> events) {
            this(boot, servers, logins, events, List.of());
        }
    }

    /** Public directory projection for separate processes without PostgreSQL. */

    public record Directory(String boot, List<Player> players, List<String> log) {}

    /** Passwords and password hashes never enter a directory response. */

    public record Player(long id, String name, String playerKey, long created, long login) {}

    /** Lobby settings applied on the next admission or room creation. */

    public record Settings(String motd, boolean signupsOpen, boolean maintenance, String maintenanceMessage, int maxPlayers, int maxRooms) {
        public static final Settings defaults = new Settings("", true, false, "", 0, 0);
    }

    /** Only a digest of the subject crosses the region link. */

    public record Rule(String subject, long expires, boolean ban, boolean chat, boolean voice, String scope, int prefix,
                       String author, String reason, String appeal) {
        /** A scoped restriction without a public explanation. */
        public Rule(String subject, long expires, boolean ban, boolean chat, boolean voice, String scope, int prefix) {
            this(subject, expires, ban, chat, voice, scope, prefix, null, null, null);
        }

        /** Creates a hub-wide restriction for an exact subject digest. */

        public Rule(String subject, long expires, boolean ban, boolean chat, boolean voice) {
            this(subject, expires, ban, chat, voice, "", 0);
        }
    }

    /** Full replacement permits expiry, revocation and reconnect without replaying commands. */

    public record Policy(Settings settings, List<Rule> rules, List<Grant> grants, Map<String, Roles> protections, Set<Long> retained) {
        /** Only a memory hub needs the API's reservation exceptions. */

        public Policy(Settings settings, List<Rule> rules, List<Grant> grants, Map<String, Roles> protections) {
            this(settings, rules, grants, protections, Set.of());
        }

        /** @param account Website reservation. @return Whether staff or sanctions protect it. */

        public boolean retains(long account) {
            return retained != null && retained.contains(account);
        }

        /** Creates a region policy without protected operator accounts. */
        public Policy(Settings settings, List<Rule> rules, List<Grant> grants) {
            this(settings, rules, grants, Map.of());
        }

        /** A web role limits sanctions without granting game authority. */
        public Roles protection(long account) {
            if (account <= 0 || protections == null || protections.isEmpty()) return Roles.PLAYER;
            return protections.getOrDefault(PlayerKeys.hash("ACCOUNT:" + account), Roles.PLAYER);
        }

        /** Creates a policy without scoped roles. */

        public Policy(Settings settings, List<Rule> rules) {
            this(settings, rules, List.of());
        }

        /**
         * @param scope Verified region scope, empty for global rules only.
         * @return The rules and grants available to one region.
         */

        public Policy forScope(String scope) {
            return forScope(scope, false);
        }

        /** @param scope Registration digest. @param official Hub-verified status. @return Applicable policy only. */

        public Policy forScope(String scope, boolean official) {
            return new Policy(settings, rules.stream().filter(r -> r.scope == null || r.scope.isEmpty() || scope.equals(r.scope))
                    .map(r -> new Rule(r.subject, r.expires, r.ban, r.chat, r.voice, "", r.prefix, r.author, r.reason, r.appeal)).toList(),
                    grants == null ? List.of() : grants.stream().filter(g -> !scope.isEmpty() && (scope.equals(g.scope) || official && g.scope.isEmpty())).toList(),
                    scope.isEmpty() || protections == null ? Map.of() : protections);
        }

        /**
         * @param account Authenticated hub account.
         * @return The explicit role or the ordinary player default.
         */

        public Roles role(long account) {
            if (account <= 0 || grants == null) return Roles.PLAYER;
            long now = System.currentTimeMillis();
            return grants.stream().filter(g -> g.account == account && (g.expires == 0 || g.expires > now))
                    .map(Grant::role).reduce(Roles.PLAYER, Roles::strongest);
        }

        public static final Policy open = new Policy(Settings.defaults, List.of());

        /**
         * @param account Hub account, or zero.
         * @param root Verified public player key, or empty.
         * @param peer Client socket.
         * @return Applicable restrictions with the longest expiry for each channel.
         */

        public Limits limits(long account, String root, SocketAddress peer) {
            return limits(account, root, "", peer);
        }

        /**
         * @param account Hub account or zero.
         * @param root Verified public player key.
         * @param device Installation identifier, if available.
         * @param peer Client socket.
         * @return The longest active restriction for each channel.
         */

        public Limits limits(long account, String root, String device, SocketAddress peer) {
            // Most servers never install a restriction.
            if (rules.isEmpty()) return Limits.none;

            String player = PlayerKeys.hash("ACCOUNT:" + account);
            String key = PlayerKeys.hash("PLAYER_KEY:" + root);
            String ip = PlayerKeys.hash("IP:" + address(peer));
            String installation = device.isEmpty() ? "" : PlayerKeys.hash("DEVICE:" + device);
            byte[] bytes = peer instanceof InetSocketAddress address && address.getAddress() != null ? address.getAddress().getAddress() : new byte[0];
            Map<Integer, String> prefixes = new java.util.HashMap<>();
            long ban = 0;
            long chat = 0;
            long voice = 0;
            for (Rule rule : rules) {
                if (rule.scope != null && !rule.scope.isEmpty()) continue;
                boolean subnet = rule.prefix > 0 && rule.prefix <= bytes.length * 8 && rule.subject.equals(prefixes.computeIfAbsent(rule.prefix,
                        bits -> PlayerKeys.hash("IP_PREFIX:" + IpPrefix.network(bytes, bits))));
                // Guests never inherit another guest's restrictions.
                if (!(account > 0 && rule.subject.equals(player)) && !(root.length() > 0 && rule.subject.equals(key)) && !rule.subject.equals(ip)
                        && !rule.subject.equals(installation) && !subnet) continue;

                if (rule.ban) ban = Math.max(ban, rule.expires);
                if (rule.chat) chat = Math.max(chat, rule.expires);
                if (rule.voice) voice = Math.max(voice, rule.expires);
            }
            return new Limits(ban, chat, voice);
        }
    }

    /** Deadlines in UTC milliseconds allow enforcement during a hub outage. */

    public record Limits(long ban, long chat, long voice) {
        public static final Limits none = new Limits(0, 0, 0);

        /** @return Whether a ban still applies. */

        public boolean banned() {
            return ban > System.currentTimeMillis();
        }
    }

    /**
     * @param peer Network or embedded socket.
     * @return The numeric peer address without a port.
     */

    public static String address(SocketAddress peer) {
        // Embedded channels have no remote IP.
        return peer instanceof InetSocketAddress remote ? remote.getAddress().getHostAddress() : "";
    }

    /** One short-lived projection for the live accounts on a single registration. */

    public record Scores(String boot, long expires, Map<Long, Integer> values) {
        /**
         * @param account Authenticated account on the region.
         * @param minimum Threshold selected by the region operator.
         * @param now Current UTC milliseconds.
         * @return Whether this snapshot authorizes a trusted seat.
         */

        public boolean permits(long account, int minimum, long now) {
            return account > 0 && minimum > 0 && minimum <= 100 && expires > now && expires <= now + SCORE_LIFETIME_MS
                    && values.getOrDefault(account, -1) >= minimum;
        }
    }

    /** The ordinal follows text on negotiated UI notices. */

    public enum NoticeKind {
        INFO, WARNING, MAINTENANCE
    }

    /** Only local, non-executable menu callbacks are permitted. */

    public record Notice(NoticeKind kind, String text, String action) {
        /** Reject unsupported actions even on an authenticated link. */

        public Notice {
            if (kind == null || text == null || text.isBlank() || !text.equals(text.strip())
                    || text.codePointCount(0, text.length()) > NetworkConstants.NOTICE_CHARACTERS
                    || text.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE)
                    || action == null || !action.isEmpty() && !(action.startsWith("server:") && MenuSchema.identifier(action.substring(7))))
                throw new IllegalArgumentException("Invalid notice.");
        }
    }

    /** Request ids are replaced by the hub before forwarding. */

    public record Command(int request, Action action, int server, String room, int session, String message, Policy policy, Scores scores,
                          Notice notice) {
        /** Trust commands have no structured notice. */

        public Command(int request, Action action, int server, String room, int session, String message, Policy policy, Scores scores) {
            this(request, action, server, room, session, message, policy, scores, null);
        }

        /** Ordinary admin commands have no trust projection. */

        public Command(int request, Action action, int server, String room, int session, String message, Policy policy) {
            this(request, action, server, room, session, message, policy, null);
        }
    }

    /** A region acknowledges a specific operation on the same connection. */

    public record Reply(int request, String result) {}
}
