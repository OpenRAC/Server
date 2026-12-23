package com.openrac.hub.admin;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.moderation.banlist.Eligibility;
import com.openrac.hub.servers.GameServer;
import com.openrac.hub.servers.ServerController;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.out.AdminPacket;
import com.openrac.net.packets.out.UiPacket;
import com.openrac.system.Environment;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Owns the hub's trusted service identities, event cursor and pending acknowledgements. */

public final class AdminController {
    private static final SecureRandom random = new SecureRandom();
    private static final String boot = UUID.randomUUID().toString();
    private static final ArrayDeque<Admin.Entry> history = new ArrayDeque<>();
    private static final AtomicInteger requests = new AtomicInteger();
    private static final Map<Integer, Pending> pending = new ConcurrentHashMap<>();
    private static long sequence;
    private static long eligibleUntil;
    private static final Map<String, Admin.Submission> submissions = new java.util.LinkedHashMap<>();

    /** Preserve authenticated requests across a missed poll. The API acknowledges only committed writes. */
    public static synchronized void submit(GameServer server, Admin.GameAction action) {
        Admin.Server registered = server.snapshot();
        if (!registered.official() || (registered.capabilities() & Admin.GAME_ACTIONS) == 0
                || action.operation() == null || action.session() < 1 || action.actor() < 0 || action.target() < 0
                || action.role() == null || action.targetRole() == null || action.member() <= 0
                || !action.id().matches("[0-9a-f-]{36}") || action.subject().length() > 64 || !action.room().matches("[A-Z0-9]{0,6}")
                || action.reason().isBlank() || action.reason().getBytes(StandardCharsets.UTF_8).length > NetworkConstants.ACTION_REASON_BYTES || action.reason().chars().anyMatch(Character::isISOControl)
                || action.evidence().size() > NetworkConstants.MAX_EVIDENCE || !List.of("OK", "DENIED").contains(action.decision())) throw new BufferUnderflowException();
        for (Admin.Evidence proof : action.evidence())
            if (!PlayerKeys.valid(proof.digest()) || proof.record().length() > 512) throw new BufferUnderflowException();
        if (submissions.size() < 512) submissions.putIfAbsent(action.id(), new Admin.Submission(server.getId(), Admin.scope(registered), action));
    }

    private static synchronized boolean complete(Admin.Command command) {
        Admin.Submission item = submissions.get(command.room());
        if (item == null || item.server() != command.server() || item.action().session() != command.session()) return false;
        submissions.remove(command.room());
        return true;
    }
    private static volatile String localKey = "";
    private static volatile String localRegion = "";
    private static volatile Admin.Policy policy = Admin.Policy.open;

    /** @return A fresh nonce for one pending TLS connection. */

    public static String nonce() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * @param publicKey The co-located API's identity in all mode.
     * @return A process-local credential for the co-located region.
     */

    public static String local(String publicKey) {
        localKey = publicKey;
        localRegion = nonce();
        return localRegion;
    }

    /**
     * @param key Raw Ed25519 public key.
     * @return Whether this key may prove an administrative identity.
     */

    public static boolean authorized(String key) {
        return PlayerKeys.valid(key) && (key.equals(localKey)
                || Arrays.stream(Environment.getString("ADMIN_KEYS", "").split(",")).map(String::strip).anyMatch(key::equals));
    }

    /**
     * @param expected Operator setting.
     * @param supplied Credential on the registration link.
     * @return Whether the configured credential matches.
     */

    public static boolean matches(String expected, String supplied) {
        return !expected.isBlank() && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param supplied Private region credential received over TLS.
     * @return Whether the hub recognizes an official deployment.
     */

    public static boolean official(String supplied) {
        return matches(localRegion, supplied) || matches(Environment.getString("OFFICIAL_SERVER_KEY", ""), supplied);
    }

    /**
     * @param server Reporting registration.
     * @param sample Untrusted telemetry from that server.
     */

    public static void accept(GameServer server, Admin.Report sample) {
        // Bound untrusted input independently of compressed size.
        if (sample.rooms().size() > 2048 || sample.sessions().size() > 4096 || sample.events().size() > 512 || sample.flags().size() > 64
                || sample.uptime() < 0 || !Double.isFinite(sample.load())) throw new BufferUnderflowException();

        for (Admin.Room room : sample.rooms()) {
            if (!room.code().matches("[A-Z0-9]{6}") || room.state() == null || !room.game().matches("[!-~]{1,32}") || room.description().length() > 128
                    || room.advert().length() > 4096 || room.capacity() < 1 || room.capacity() > 24) throw new BufferUnderflowException();
        }
        for (Admin.Member member : sample.sessions()) {
            if (member.session() < 1 || member.account() < 0 || member.name().length() > 64 || member.ip().length() > 64 || member.disc() == null
                    || member.version().length() > 64 || member.build().length() > 128 || member.room().length() > 6 || member.modSet().length() > 64
                    || member.integrity().length() > 32 || member.playerKey().length() > 64 || member.drops().size() > 64
                    || member.sends() < 0 || member.received() < 0 || member.udpSends() < 0 || member.tcpFallback() < 0) throw new BufferUnderflowException();

            member.drops().forEach((reason, count) -> {
                if (!reason.matches("[A-Z0-9_]{1,48}") || count < 0) throw new BufferUnderflowException();
            });
        }
        List<Admin.Event> events = new ArrayList<>();
        for (Admin.Event event : sample.events()) {
            // A region cannot manufacture an administrator's audit trail.
            if (event.type() == null || event.evidence() != null || event.type() == Admin.Kind.ADMIN_ACTION || event.type() == Admin.Kind.SUSPICIOUS
                    || !event.reason().matches("[A-Z0-9_]{1,48}") || !event.channel().matches("[A-Z0-9_]{0,48}")
                    || event.count() <= 0 || event.count() > Integer.MAX_VALUE || event.room().length() > 6) throw new BufferUnderflowException();

            // Only a challenge round may be displayed as a server integrity observation.
            if (event.type() == Admin.Kind.INTEGRITY && (event.round() <= 0 || event.count() != 1 || !event.channel().isEmpty()
                    || !List.of("PASS", "MISSING", "MISMATCH", "TIE").contains(event.reason()))) throw new BufferUnderflowException();

            Admin.Completed match = event.match();
            if (match != null) {
                if (event.type() != Admin.Kind.ROOM || !event.reason().equals("COMPLETED") || match.players().size() > 24
                        || match.durationMillis() < 0 || match.durationMillis() > 31_536_000_000L || !match.game().matches("[!-~]{1,32}"))
                    throw new BufferUnderflowException();

                for (Admin.Participant player : match.players())
                    if (player.account() < 0 || player.name().length() > 64) throw new BufferUnderflowException();
            }
            events.add(event);
        }
        /* A separate optional field keeps old hubs from processing claims as server observations. */
        for (Admin.Event flag : sample.flags()) {
            if (flag == null || flag.room() == null || flag.type() != Admin.Kind.SUSPICIOUS || flag.match() != null || flag.evidence() == null
                    || flag.count() != 1 || flag.round() != 0 || flag.account() < 0 || !flag.room().matches("[A-Z0-9]{6}")
                    || flag.account() > 0 && flag.account() == flag.evidence().reporter()
                    || flag.reason() == null || !flag.evidence().matches(flag.channel(), flag.reason(), flag.session()))
                throw new BufferUnderflowException();
            events.add(flag);
        }
        server.report(new Admin.Report(sample.uptime(), sample.load(), sample.draining(), sample.sessions(), sample.rooms(), List.of()));
        boolean official = server.snapshot().official();
        for (Admin.Event event : events) {
            // Unmanaged observations cannot claim a verified match association.
            if (!official && event.resultId() != null)
                event = new Admin.Event(event.type(), event.room(), event.account(), event.session(), event.reason(), event.channel(),
                        event.count(), event.round(), event.time(), event.match(), event.evidence());

            publish(server.getId(), event);
        }
    }

    /**
     * @param server Source registration, zero for hub events.
     * @param event Event with no personal address or message body.
     */

    public static synchronized void publish(int server, Admin.Event event) {
        history.addLast(new Admin.Entry(++sequence, server, event));
        // Polling consumers use the sequence to avoid double counting.
        while (history.size() > 4096) history.removeFirst();
    }

    /** @return Public memory profiles only, for a separate ephemeral API. */

    public static Admin.Directory directory() {
        // A PostgreSQL deployment already has shared identity storage.
        if (!(AccountController.getStore() instanceof MemoryAccountStore memory)) throw new BufferUnderflowException();

        List<Admin.Player> players = memory.entries().stream().map(entry -> new Admin.Player(entry.account().id(), entry.account().name(), entry.key(),
                entry.created().toEpochMilli(), entry.login() == null ? 0 : entry.login().toEpochMilli())).toList();
        return new Admin.Directory(boot, players, memory.history());
    }

    /**
     * @param request Current hub boot and listing id.
     * @return The named publication without repeating it on every heartbeat.
     */

    public static Admin.Menus menus(Admin.MenuRequest request) {
        // Listing ids may be reused after a hub restart.
        if (boot.equals(request.boot())) {
            for (GameServer server : ServerController.registered())
                if (server.getId() == request.server() && server.getMenus() != null) return server.getMenus();
        }

        return new Admin.Menus(null, false);
    }

    /**
     * @param after Last sequence seen by the caller.
     * @return Registrations, hub logins and unseen events.
     */

    public static Admin.Snapshot snapshot(long after) {
        List<Admin.Server> servers = ServerController.registered().stream().map(GameServer::snapshot).toList();
        synchronized (AdminController.class) {
            return new Admin.Snapshot(boot, servers, AccountController.logins(), history.stream().filter(entry -> entry.sequence() > after).toList(),
                    submissions.values().stream().limit(32).toList());
        }
    }

    /**
     * @param api Authenticated API.
     * @param command Requested operation.
     */

    public static void execute(Channel api, Admin.Command command) {
        if (command.action() == Admin.Action.GAME_RESULT && !complete(command)) {
            reply(api, "ALREADY_RECEIVED");
            return;
        }
        // A policy replaces every previous rule, including revoked bans.
        if (command.action() == Admin.Action.POLICY) {
            install(command);
            reply(api, "OK");
            return;
        }
        for (GameServer server : ServerController.registered()) {
            if (server.getId() != command.server()) continue;

            // Telemetry participation alone never implies action consent.
            if ((server.getCapabilities() & Admin.ACTIONS) == 0) {
                reply(api, "ACTIONS_DISABLED");
                return;
            }

            // Registration numbers can repeat after a hub restart.
            if (command.action() == Admin.Action.TRUST) {
                Admin.Scores scores = command.scores();
                if ((server.getCapabilities() & Admin.TRUST_SCORES) == 0 || scores == null || !boot.equals(scores.boot())
                        || scores.values().size() > 4096 || scores.expires() <= System.currentTimeMillis()) {
                    reply(api, "STALE_REGISTRATION");
                    return;
                }

                AdminPacket.send(server.getChannel(), Admin.Op.APPLY, command);
                reply(api, "OK");
                return;
            }

            if (command.action() == Admin.Action.GAME_RESULT) {
                AdminPacket.send(server.getChannel(), Admin.Op.APPLY, command);
                reply(api, "OK");
                return;
            }
            int id = requests.incrementAndGet();
            Pending request = new Pending(api, server);
            pending.put(id, request);
            api.eventLoop().schedule(() -> {
                if (pending.remove(id, request)) reply(api, "ACTION_TIMEOUT");
            }, 3, TimeUnit.SECONDS);
            AdminPacket.send(server.getChannel(), Admin.Op.APPLY, new Admin.Command(id, command.action(), command.server(),
                    command.room(), command.session(), command.message(), null, null, command.notice()));
            return;
        }
        reply(api, "SERVER_NOT_FOUND");
    }

    /**
     * @param server Only the original channel may complete the request.
     * @param result Correlated result.
     */

    public static void acknowledge(GameServer server, Admin.Reply result) {
        if (ServerController.policyReply(server, result)) return;

        Pending request = pending.get(result.request());
        // Ignore late replies and guessed ids from other regions.
        if (request == null || request.server != server || !pending.remove(result.request(), request)) return;

        String code = switch (result.result()) {
            case "OK", "ROOM_NOT_FOUND", "MEMBER_NOT_FOUND", "ACTIONS_DISABLED" -> result.result();
            default -> "ACTION_FAILED";
        };
        reply(request.api, code);
    }

    /** Delivers one terminal response per serialized API request. */

    private static void reply(Channel api, String result) {
        AdminPacket.send(api, Admin.Op.RESPONSE, new Admin.Reply(0, result));
    }

    /**
     * @param update Effective restrictions loaded from storage or the authenticated API.
     */

    public static synchronized void install(Admin.Command update) {
        boolean unchanged = policy.equals(update.policy());
        policy = update.policy();
        // The newly installed policy now guards these memory reservations.
        if (policy.retained() != null && AccountController.getStore() instanceof MemoryAccountStore memory)
            memory.published(policy.retained());
        eligibleUntil = Eligibility.until(update.message(), System.currentTimeMillis());
        AccountController.enforce();
        for (GameServer server : ServerController.registered()) synchronize(server, unchanged);
    }

    /**
     * @param server A newly registered or already participating region.
     */

    public static synchronized void synchronize(GameServer server) {
        synchronize(server, false);
    }

    /** A nonzero request uses the region's existing acknowledgement after RegionAdmin.apply. */

    private static void synchronize(GameServer server, boolean unchanged) {
        if ((server.getCapabilities() & Admin.ACTIONS) == 0) return;

        int request = Eligibility.required() ? ServerController.offerPolicy(server, requests.incrementAndGet(), eligibleUntil, unchanged) : 0;
        // Bind grants to the authenticated registration before broadcasting policy.
        String scope = (server.getCapabilities() & Admin.GAME_ACTIONS) == 0 ? "" : Admin.scope(server.snapshot());
        AdminPacket.send(server.getChannel(), Admin.Op.APPLY, new Admin.Command(request, Admin.Action.POLICY, server.getId(), "", 0, "", policy.forScope(scope, server.snapshot().official())));
    }

    /**
     * @param channel New client connection.
     * @return Whether admission can continue.
     */

    public static boolean admit(Channel channel) {
        Admin.Settings settings = policy.settings();
        if (!settings.maintenance() && !policy.limits(0, "", channel.remoteAddress()).banned()) return true;

        channel.writeAndFlush(new UiPacket(Opcodes.Ui.NOTICE, settings.maintenanceMessage())).addListener(ChannelFutureListener.CLOSE);
        return false;
    }

    /** @return Current admission and moderation policy. */

    public static Admin.Policy policy() {
        return policy;
    }

    /** Routing state retained until the region acknowledges or the timeout fires. */

    private record Pending(Channel api, GameServer server) {}
}
