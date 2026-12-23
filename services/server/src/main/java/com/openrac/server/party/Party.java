package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.RelayKind;
import com.openrac.net.packets.RoomChannel;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.results.SignedResult;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.chat.ChatRouter;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.fairplay.Flags;
import com.openrac.server.hub.Telemetry;
import com.openrac.server.net.SecureDatagram;
import com.openrac.server.net.VoiceRouter;
import com.openrac.server.relay.DropReason;
import com.openrac.server.relay.RelayFrame;
import com.openrac.server.relay.RelayState;
import com.openrac.server.results.MatchTracker;
import com.openrac.server.results.ResultOutbox;
import com.openrac.system.Environment;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.Log;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * A group of players linked under one host. The host's game is authoritative, so members' game
 * data goes to the host and the host's goes to the members. Membership only changes through
 * {@link PartyController}, while sends iterate a snapshot from any thread. Its room holds a number
 * of game slots, which a console with two local players fills two of.
 */

public class Party {
    private static final AtomicInteger nextGeneration = new AtomicInteger();

    private final Map<Session, StateWindow> movement = new HashMap<>();
    private final Set<Session> typed = new HashSet<>();
    private int stateGeneration; // Zero disables the extension in staging.
    private final PingRouter.Markers pings = new PingRouter.Markers();
    private final Flags flags = new Flags(Environment.getBoolean("FAIRPLAY_AFK", false));
    private final VoiceRouter voice = new VoiceRouter();
    private final Map<Integer, Admin.Participant> participants = new HashMap<>();
    private final Set<String> startingKeys = new HashSet<>();
    private final Map<String, Long> hostActions = new HashMap<>();
    private long started;
    private final long created = System.currentTimeMillis();
    private final String reportGroup = java.util.UUID.randomUUID().toString();

    /**
     * @return Unique report group, independent of reusable party codes.
     */

    public String reportGroup() {
        return reportGroup;
    }

    /**
     * @return The current movement generation, or zero while staging.
     */

    public synchronized int generation() {
        return stateGeneration;
    }

    private final String code;
    private volatile Session host; // Read from other members' threads, written under the party lock.
    private final String description;
    private final String family; // The host's game family: only its own family sees or joins it.
    IntegrityRound integrity; // Under the party lock for one started match.
    private volatile MatchTracker match;
    private int epoch; // One more at each change of host.
    private volatile byte[] advert = new byte[0];
    private volatile int admissionSize;
    private final Rac3Relay gameRelay;
    private final int size; // Game slots it holds: what its host asked for, within its family's.
    private volatile MatchState state = MatchState.STAGING; // As the host last said.
    private volatile boolean admitsJoins; // Whether a started match still takes newcomers.

    private final Map<Session, Integer> slots = new ConcurrentHashMap<>(); // Each member's stable slot.

    private final List<Session> members = new CopyOnWriteArrayList<>();
    private static final AtomicInteger revisions = new AtomicInteger();
    final int creator;
    private String creatorIdentity; // Empty once the creator has left; only touched under the controller's lock.
    final String creatorAddress;
    PartyPolicy policy = PartyPolicy.OPEN;
    boolean versioned;
    boolean extendedPolicy;
    int revision = revisions.incrementAndGet();
    private final Set<String> textMutes = ConcurrentHashMap.newKeySet();
    private final Set<String> voiceMutes = ConcurrentHashMap.newKeySet();

    /**
     * Retains a mute through host migration and rejoins.
     * @param target Affected member.
     * @param microphone True for voice, false for text.
     */

    public void mute(Session target, boolean microphone) {
        (microphone ? voiceMutes : textMutes).add(AdmissionPolicy.identity(target));
        if (microphone) target.publishVoiceMute();
    }

    /**
     * @param target Current member.
     * @param microphone True for voice, false for text.
     * @return Whether the creator muted this member in this game.
     */

    public boolean muted(Session target, boolean microphone) {
        Set<String> muted = microphone ? voiceMutes : textMutes;
        return !muted.isEmpty() && muted.contains(AdmissionPolicy.identity(target));
    }

    /**
     * @return Voice mode selected by the creator or the legacy open default.
     */

    public int voicePolicy() {
        return extendedPolicy ? policy.voice() : 1;
    }

    private final Set<String> kicked = new HashSet<>(); // Only touched under the controller's lock.
    private final Set<Integer> declined = new HashSet<>(); // Only touched under the controller's lock.
    private List<Integer> successors = List.of(); // Only touched under the controller's lock.
    private final Set<Integer> retired = new HashSet<>(); // Slots of leavers while a match runs; under the lock.
    private final Set<Session> joining = ConcurrentHashMap.newKeySet(); // Members not yet told who is here.

    /**
     * Creates a party with its host as the first member.
     * @param code The join code.
     * @param host The session that created the party.
     * @param description The sanitised text shown in party lists, empty for none.
     * @param family The host's game family.
     * @param size The game slots it holds.
     */

    public Party(String code, Session host, String description, String family, int size) {
        this.code = code;
        creator = host.getId();
        creatorIdentity = AdmissionPolicy.identity(host);
        creatorAddress = com.openrac.net.packets.model.Admin.address(host.getChannel().remoteAddress());
        this.host = host;
        this.description = description;
        this.family = family;
        this.size = size;
        admissionSize = size;
        // Only RAC3 families have relay rules to enforce.
        this.gameRelay = switch (family) {
            case "rac3-60-1", "rac3-pal-1", "rac3-ntsc-1" -> new Rac3Relay(this);
            default -> null;
        };

        members.add(host);
        slots.put(host, 0);
    }

    /**
     * @param actor Member requesting removal.
     * @param member Target console.
     * @return A server-derived reason safe for the operational log.
     */

    public synchronized PartyController.KickReason kickReason(Session actor, Session member) {
        // Only a host selection is classified as idle removal.
        if (host != actor) return PartyController.KickReason.MODERATOR;

        // A retained seat has no current input stream.
        if (member.isAway()) return PartyController.KickReason.HOST_AWAY;

        // Missing summaries leave the ordinary host decision intact.
        if (flags.idle(member, seats(), System.nanoTime())) return PartyController.KickReason.HOST_IDLE;

        return PartyController.KickReason.HOST;
    }

    /** Record only discretionary kicks, never removal by a server operator or an idle timeout. */
    synchronized void hostAction(Session actor, long now) {
        if (state != MatchState.STARTED || host != actor) return;
        if (!actor.getPlayerKey().isEmpty()) hostActions.put(AdmissionPolicy.identity(actor), now);
        if (match != null) match.hostAction(actor, now);
    }

    synchronized void useIdleRule() {
        flags.enableIdle();
    }

    synchronized boolean unstableHost(long now) {
        return state == MatchState.STARTED && flags.unstable(host, now);
    }

    synchronized boolean removeIdle(Session target, long now) {
        return policy.removeIdle() && state == MatchState.STARTED && !target.isAway() && flags.idle(target, seats(), now);
    }

    /** Serialize observations with departures, migration and validated seat assignments. */
    public synchronized void observe(Session sender, int op, InputBuffer body) {
        if (gameRelay != null && !joining.contains(sender))
            flags.receive(this, sender, gameRelay.map(), gameRelay.mode(), op, body, System.nanoTime());
    }

    /** Only the continuous four-pad stream measures silence, never a sparse command or a replay. */
    private void observeMovement(Session sender, RelayFrame frame) {
        if (gameRelay != null && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM)
            flags.movement(this, sender, gameRelay.map(), gameRelay.mode(), System.nanoTime());
    }

    /**
     * Routes a ping under the party lock, which serializes delivery with seat changes and generation publication.
     * @param sender The member that pinged.
     * @param body The ping payload.
     * @param now The current time in milliseconds.
     */

    synchronized void ping(Session sender, InputBuffer body, long now) {
        pings.route(this, sender, body, now);
    }

    /**
     * Sends membership and settings together, after INFO and SLOTS.
     */

    public synchronized void publishRoster() {
        // Joining members must learn the member list first.
        if (joining.isEmpty()) {
            ChatRouter.roster(this, members);
            publishVoice();

            // Games without a relay have no ping markers.
            if (gameRelay != null) pings.publish(this, gameRelay.pingMap(), false);
        }
    }

    /**
     * Publishes the voice audience, which the relay's settings decide.
     */

    private void publishVoice() {
        // Games without a relay have no voice audience.
        if (gameRelay != null) voice.publish(this, gameRelay.individual());
    }

    /**
     * Sends a packet to every member.
     * @param packet The packet to send.
     */

    public void broadcast(OutgoingPacket packet) {
        for (Session member : members) member.send(packet);
    }

    /**
     * Forwards game data along the party's links.
     * @param sender The member that sent the data.
     * @param target From the host, a member's session id or the broadcast target.
     * @param packet The data packet to forward.
     */

    public void forward(Session sender, int target, OutgoingPacket packet) {
        forward(sender, target, member -> member.send(packet));
    }

    /**
     * Hands game data to each recipient along the party's links.
     * @param sender The member that sent the data.
     * @param target From the host, a member's session id or the broadcast target.
     * @param delivery Sends the data to one recipient.
     */

    public void forward(Session sender, int target, Consumer<Session> delivery) {
        // A member's data only ever goes to the authoritative host.
        if (sender != host) {
            if (!host.isAway()) delivery.accept(host);

            return;
        }

        for (Session member : members) {
            // The host already has its own data.
            if (member == host) continue;

            // Nothing reaches a member whose connection dropped.
            if (member.isAway()) continue;

            // Broadcast reaches everyone, otherwise only the named member.
            if (target == NetworkConstants.BROADCAST || member.getId() == target) delivery.accept(member);
        }
    }

    /**
     * Relays game data between members, any of whom may send to any other.
     * @param sender The member that sent the data.
     * @param target A member's session id, or the broadcast target for every other member.
     * @param frame The relayed frame to deliver.
     * @param data The complete payload, beginning with the relay kind.
     * @return Whether the party accepted the frame.
     */

    public synchronized boolean relay(Session sender, int target, RelayFrame frame, byte[] data) {
        // The game relay vets each frame before anybody receives it.
        if (gameRelay != null && !gameRelay.accept(sender, target, data)) return false;

        observeMovement(sender, frame);
        if (stateGeneration != 0 && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM && reaches(sender, target))
            sender.reports.movement(stateGeneration, data, Clock.now());
        // A kinds frame marks its sender as speaking typed frames.
        if (gameRelay != null && frame.getKind() == RelayKind.KINDS) typed.add(sender);

        // Legacy members only need a rewritten frame in mixed rooms.
        SecureDatagram link = sender.datagrams();
        boolean translate = gameRelay != null && link != null && link.state() && frame.getKind() == RelayKind.TYPED
                && typed.size() < members.size();
        // Only a translated room needs a legacy copy.
        RelayFrame legacy = translate ? frame.legacy(data) : frame;
        recipients(sender, target, member -> {
            SecureDatagram recipient = member.datagrams();
            // Typed or negotiated recipients keep the original frame.
            member.relay(typed.contains(member) || recipient != null && recipient.state() ? frame : legacy);
        });
        return true;
    }

    /**
     * Commits a movement sequence only after the ordinary RAC3 checks, on either transport. A send racing a departure counts as delivered.
     * @param sender The member that sent the state.
     * @param target A member's session id, or the broadcast target.
     * @param frame The relayed frame.
     * @param data The complete payload, beginning with the relay kind.
     * @param state The parsed state header.
     * @return Why the frame was dropped, or null when it was delivered or had no recipient.
     */

    public synchronized DropReason relayState(Session sender, int target, RelayFrame frame, byte[] data, RelayState state) {
        // Only admitted members of this party's relay may send state.
        if (gameRelay == null || sender.getParty() != this || joining.contains(sender) || !state.eligible(frame)) return DropReason.INVALID;

        // A frame from an older generation is stale.
        if (stateGeneration == 0 || state.generation() != stateGeneration) return DropReason.STALE;

        // State frames pass the same checks as ordinary relay.
        if (!gameRelay.accept(sender, target, data, true)) return DropReason.INVALID;

        // A send racing a departure is not an error.
        if (!reaches(sender, target)) {
            // Building the message costs more than the check.
            if (Log.isVerbose()) Log.verbose("Relay state ignored party=" + code + " session=" + sender.getId()
                    + " client=" + getSlot(sender) + " target=" + target + " seq=" + Integer.toUnsignedString(state.sequence())
                    + " reason=no-recipient.");
            return null;
        }
        StateWindow window = movement.computeIfAbsent(sender, key -> new StateWindow());

        // Replayed or reordered movement is dropped.
        if (!window.accept(state.sequence(), (int) (frame.getKey() & 1))) return DropReason.STALE;

        observeMovement(sender, frame);
        if (stateGeneration != 0 && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM && reaches(sender, target))
            sender.reports.movement(stateGeneration, data, Clock.now());
        RelayState.Delivery delivery = state.new Delivery(frame, data);
        boolean paired = sender == host && gameRelay.pendingPair();
        recipients(sender, target, member -> delivery.send(member, typed.contains(member), paired));
        return null;
    }

    /**
     * Hands each recipient to a delivery. All DME paths use session targets, including peer-to-peer sends between two non-hosts.
     * @param sender The member that sent the data.
     * @param target A member's session id, or the broadcast target.
     * @param delivery What to do for each recipient.
     */

    private void recipients(Session sender, int target, Consumer<Session> delivery) {
        for (Session member : members) {
            // Joining members hear nothing until they are admitted.
            if (member == sender || joining.contains(member)) continue;

            // Broadcast reaches everyone, otherwise only the named member.
            if (target == NetworkConstants.BROADCAST || member.getId() == target) delivery.accept(member);
        }
    }

    /**
     * Forgets a resumed member's relay kinds, since the new channel must advertise them again even for a retained slot.
     * @param session The session that resumed.
     */

    synchronized void resumed(Session session) {
        if (match != null) match.resume(session, Clock.now());
        if (integrity != null) integrity.left(session);
        typed.remove(session);
        refreshState();
    }

    /**
     * Starts a new state generation. A new match or change in membership retires both queued datagrams and source counters.
     */

    private void refreshState() {
        // Staging with no generation has nothing to retire.
        if (gameRelay == null || state == MatchState.STAGING && stateGeneration == 0) return;

        pings.publish(this, gameRelay.pingMap(), true);
        movement.clear();

        // Only a started match gets a generation, and zero never wraps in.
        stateGeneration = state == MatchState.STARTED ? nextGeneration.updateAndGet(n -> n == -1 ? 1 : n + 1) : 0;
        flags.reset(stateGeneration, members);
        OutgoingPacket generation = new OutgoingPacket(Packets.STATE_GENERATION.ordinal());
        generation.writeInt(stateGeneration);
        for (Session member : members) {
            SecureDatagram link = member.datagrams();
            // Only negotiated links understand the generation packet.
            if (link != null && link.state() && !joining.contains(member)) member.send(generation);
        }
        Log.debug("Relay state party=" + code + " gen=" + Integer.toUnsignedString(stateGeneration) + " host=" + host.getId() + ".");
    }

    /**
     * Says whether a frame has any recipient, by the same rule as recipients().
     * @param sender The member sending.
     * @param target A member's session id, or the broadcast target.
     * @return Whether relay() would hand the frame to anybody.
     */

    synchronized boolean reaches(Session sender, int target) {
        // Only a member already told who is here can receive.
        for (Session member : members)
            if (member != sender && !joining.contains(member)
                    && (target == NetworkConstants.BROADCAST || member.getId() == target)) return true;

        return false;
    }

    /**
     * Says whether a session may join, and why not. Called under the controller's lock.
     * @param session The session asking, with its players set.
     * @return The refusal to send, or null when it may join.
     */

    ErrorPacket check(Session session) {
        return AdmissionPolicy.check(this, session, session.getPlayers(), false, false);
    }

    boolean admitsJoins() {
        return admitsJoins;
    }

    /**
     * Adds a member, which hears nobody's frames until {@link #admit(Session)}. Called under the
     * controller's lock, after {@link #check(Session)} found a slot.
     * @param session The session joining.
     */

    synchronized void add(Session session) {
        joining.add(session);
        slots.put(session, getFreeSlot());
        members.add(session);
    }

    /**
     * Lets a newcomer that has its member list hear the others' frames. Called under the lock.
     * @param session The session that joined.
     */

    synchronized void admit(Session session) {
        joining.remove(session);
        // Late joins belong in the result even after leaving early.
        if (state == MatchState.STARTED) record(session);

        refreshState();
        // Only clients that check data take part in votes.
        if (integrity != null && session.checksData()) integrity.joined();
    }

    /**
     * Removes a member. Called under the controller's lock.
     * @param session The session leaving.
     */

    synchronized void remove(Session session) {
        remove(session, session.isAway() ? Opcodes.Participation.AWAY : Opcodes.Participation.LEFT);
    }

    synchronized void remove(Session session, Opcodes.Participation reason) {
        if (reason == Opcodes.Participation.LEFT || reason == Opcodes.Participation.AWAY) hostAction(session, Clock.now());
        if (match != null) match.leave(session, reason, Clock.now());
        // Seats and votes must forget the leaver.
        if (gameRelay != null) gameRelay.leave(session);
        if (integrity != null) integrity.left(session);
        members.remove(session);
        typed.remove(session);
        refreshState();
        joining.remove(session);

        Integer slot = slots.remove(session);

        // A running match reserves departed player slots.
        if (slot != null && state == MatchState.STARTED) retired.add(slot);
    }

    /**
     * Keeps a removed member out of match finding. Called under the controller's lock.
     * @param session The session the host removed.
     */

    void markKicked(Session session) {
        // Count a kick once per identity in this room.
        if (kicked.add(AdmissionPolicy.identity(session))) Telemetry.event(Admin.Kind.ROOM, session, this, "KICK", 0);
    }

    /**
     * Called under the controller's lock.
     * @param session A session to check.
     * @return Whether the host removed the session.
     */

    boolean hasKicked(Session session) {
        return gameRelay != null && wasKicked(session);
    }

    boolean wasKicked(Session session) {
        return kicked.contains(AdmissionPolicy.identity(session));
    }

    /**
     * Takes the host's word on who follows it. Called under the controller's lock.
     * @param ids Session ids, the first choice first.
     */

    void setSuccessors(List<Integer> ids) {
        successors = ids;
    }

    /**
     * Keeps a member that could not take over from being asked again. Called under the controller's
     * lock.
     * @param session The session that declined.
     */

    void decline(Session session) {
        declined.add(session.getId());
    }

    /**
     * Finds who hosts next: the host's first choice still here. Called under the controller's lock.
     * @return The session, or null when nobody can, as with a host that named nobody.
     */

    Session nextHost() {
        for (int id : successors) {
            if (declined.contains(id)) continue;

            for (Session member : members) if (member.getId() == id && member != host && !member.isAway()) return member;
        }

        // Only some games can hand the host role over.
        if (!Constants.electsHost(family)) return null;

        Session next = null;

        for (Session member : members) {
            // The host, dropped, declining or joining members cannot host.
            if (member == host || member.isAway() || declined.contains(member.getId()) || joining.contains(member)) continue;

            // Every game picks the same one: the lowest slot.
            if (next == null || slots.getOrDefault(member, Constants.MAX_SLOTS) < slots.getOrDefault(next, Constants.MAX_SLOTS)) next = member;
        }

        return next;
    }

    /**
     * Makes the session the host. Called under the controller's lock.
     * @param session The new host.
     * @return The new epoch.
     */

    synchronized int changeHost(Session session) {
        // A new host sends its settings from scratch.
        if (gameRelay != null) gameRelay.elect();

        host = session;
        revision = revisions.incrementAndGet();
        refreshState();

        epoch++;
        if (match != null) match.elect(session, epoch, Clock.now());
        return epoch;
    }

    /**
     * @param identity A player's identity, as {@link AdmissionPolicy#identity}.
     * @return Whether that player opened this party and is still in it.
     */

    boolean isCreatedBy(String identity) {
        return creatorIdentity.equals(identity);
    }

    /**
     * Forgets who opened the party once they have left it, so that they can open another while this one goes on.
     * @param session The member who left.
     */

    void forgetCreator(Session session) {
        if (session.getId() == creator) creatorIdentity = "";
    }

    /**
     * @return Whether the party has a host who named a successor.
     */

    boolean hasSuccessors() {
        return !successors.isEmpty();
    }

    /**
     * @return Whether the party waits for a host that dropped.
     */

    boolean isWaiting() {
        return host.isAway();
    }

    /**
     * @param member Participant joining the current match.
     */

    private void record(Session member) {
        participants.put(member.getId(), new Admin.Participant(member.getAccountId(), member.getName()));
    }

    /** A room can end without the host first sending STAGING. */

    synchronized void finish() {
        stopVoting("STAGING_OR_CLOSE");
        endResults();
        if (participants.isEmpty()) return;

        Admin.Room room = snapshot();
        Telemetry.complete(this, new Admin.Completed(family, room.map(), room.mode(), (System.nanoTime() - started) / 1_000_000L,
                List.copyOf(participants.values())));
        if (participants.size() > 1 && room.map() >= 40 && room.map() <= 55) {
            Set<String> played = new HashSet<>();
            // Short games can incur a loss without unlocking free chat.
            if (System.nanoTime() - started >= 30_000_000_000L) {
                for (Session member : members) {
                    String key = AdmissionPolicy.identity(member);
                    if (startingKeys.contains(key) && !member.isAway()) played.add(key);
                }
            }
            hostActions.values().removeIf(at -> Clock.now() - at > 60_000);
            com.openrac.server.moderation.ModerationStore.local.completed(played, hostActions.keySet());
        }
        startingKeys.clear();
        hostActions.clear();
        participants.clear();
    }

    /** @return Validated settings and the opaque advert, under the relay lock. */

    public synchronized Admin.Room snapshot() {
        // Only RAC3 currently decodes world settings.
        int map = gameRelay == null ? 0 : gameRelay.map();
        int mode = gameRelay == null ? 0 : gameRelay.mode();
        return new Admin.Room(code, family, map, mode, host.getId(), stateGeneration, state, size, description,
                java.util.Base64.getEncoder().encodeToString(advert), created);
    }

    /**
     * @return The join code.
     */

    public String getCode() {
        return code;
    }

    /**
     * @return The host's session.
     */

    public Session getHost() {
        return host;
    }

    /**
     * @return The text shown in party lists, empty for none.
     */

    public String getDescription() {
        return description;
    }

    /**
     * @return The host's game family, which every member plays.
     */

    public String getFamily() {
        return family;
    }

    /**
     * @return The current members, host included.
     */

    public List<Session> getMembers() {
        return members;
    }

    /**
     * @param session A session to check.
     * @return Whether the session is the party's host.
     */

    public boolean isHost(Session session) {
        return session == host;
    }

    /**
     * @return The lowest slot neither held nor retired, or -1 when the room has none.
     */

    int getFreeSlot() {
        for (int slot = 0; slot < size; slot++) {
            // Held slots stay with members, retired ones with the match.
            if (slots.containsValue(slot) || retired.contains(slot)) continue;

            return slot;
        }

        return -1;
    }

    /**
     * @return The game slots the members' consoles fill.
     */

    public int getPlayers() {
        int players = 0;

        for (Session member : members) players += member.getPlayers();

        return players;
    }

    /**
     * @param session A member.
     * @return Its slot, or -1 when it is not a member.
     */

    public int getSlot(Session session) {
        return slots.getOrDefault(session, -1);
    }

    /**
     * @return How many game slots the party holds, the host included.
     */

    public int getSize() {
        return size;
    }

    /**
     * @return Where the match stands, as the host last said.
     */

    public MatchState getState() {
        return state;
    }

    /**
     * @return A snapshot suitable for chat, voice and ping routing.
     */

    public synchronized List<Seat> seats() {
        // Without a relay nobody has a seat.
        return gameRelay == null ? List.of() : gameRelay.seats();
    }

    /**
     * A shared display cannot deliver a private message to only one of its players.
     * @param member Sending or receiving console.
     * @return Its team, or -1 until every local player is placed on the same team.
     */

    public synchronized int team(Session member) {
        // Without a relay nobody has a team.
        return gameRelay == null ? -1 : gameRelay.team(member);
    }

    /**
     * @return The UDP loop's copy of this party's audience.
     */

    public VoiceRouter voice() {
        return voice;
    }

    /**
     * Replaces the bytes the party is listed with.
     * @param advert The host's bytes, already within the limit.
     */

    public void setAdvert(byte[] advert) {
        admissionSize = gameRelay != null && advert.length != 0 ? Rac3Advert.limit(advert, size) : size;
        this.advert = advert;
    }

    int admissionSize() {
        return admissionSize;
    }

    /**
     * Takes the host's word on its match. Called under the controller's lock.
     * @param state Whether the match is staging or started.
     * @param admitsJoins Whether a started match still takes newcomers.
     */

    synchronized void setState(MatchState state, boolean admitsJoins) {
        if (this.state != state) {
            if (state == MatchState.STARTED) {
                // A repeated START after Game Over cannot reopen voting.
                if (SignedResult.FAMILY.equals(family)) integrity = new IntegrityRound();

                started = System.nanoTime();
                startResults();
                for (Session member : members) {
                    record(member);
                    if (!member.getPlayerKey().isEmpty()) startingKeys.add(AdmissionPolicy.identity(member));
                }
            } else finish();
        }

        // Returning to staging wipes the relay's per-match seat data.
        if (gameRelay != null && this.state != state && state == MatchState.STAGING) gameRelay.staging();

        boolean changed = this.state != state;
        if (changed) revision = revisions.incrementAndGet();
        this.state = state;

        // Voice and generation only follow a real change.
        if (changed) {
            publishVoice();
            refreshState();
        }
        this.admitsJoins = admitsJoins;

        // Back in staging, the slots of those who left are free again.
        if (state == MatchState.STAGING) retired.clear();
    }

    /** Freeze the accepted settings before staging or a change of host can overwrite them. */
    private void startResults() {
        ResultOutbox service = ResultOutbox.current();
        if (service == null || !SignedResult.FAMILY.equals(family) || (host.extensions() & Opcodes.EXT_RESULTS) == 0) return;
        List<Session> starting = List.copyOf(members);
        if (gameRelay.map() == 0 || starting.size() < 2 || seats().size() != getPlayers()) {
            Log.debug("Result drop party=" + code + " reason=incomplete-roster.");
            return;
        }
        match = new MatchTracker(this, epoch, gameRelay.map(), gameRelay.mode(), gameRelay.rules(), gameRelay.limit(), gameRelay.individual(),
                service.issuer(), Clock.now(), result -> service.submit(result, starting));
    }

    /**
     * Retires the pending ballot without clearing the signed result tracker.
     * @param reason Validated match boundary.
     */

    synchronized void stopVoting(String reason) {
        // Several end signals normally arrive for the same match.
        if (integrity == null) return;

        integrity = null;
        Log.info("Integrity stopped party=" + code + " reason=" + reason + ".");
    }

    synchronized void endResults() {
        if (match != null) match.partial(Clock.now());
        match = null;
    }

    synchronized void ready(Session member, long now) {
        if (match != null) match.ready(member, now);
    }

    synchronized void away(Session member, long now) {
        if (integrity != null) integrity.left(member);
        if (match != null) match.leave(member, Opcodes.Participation.AWAY, now);
    }

    /** @return The active signed match id, if the host negotiated results. */

    public java.util.UUID resultId() {
        MatchTracker current = match;
        // Telemetry must never acquire the party lock under its event lock.
        return current == null ? null : current.id();
    }

    MatchTracker match() {
        return match;
    }

    /**
     * @param sender Reporting session.
     * @param terminal Whether the report claims a final score.
     * @param data Observation bytes.
     * @return Whether the current host supplied an accepted observation.
     */

    public synchronized boolean observe(Session sender, boolean terminal, ByteBuffer data) {
        return observe(sender, terminal, data, Clock.now());
    }

    /**
     * @param sender Reporting member.
     * @param terminal Whether this is a final.
     * @param data Observation payload.
     * @param now Monotonic receipt time.
     * @return Whether the report matched the current roster and broadcast.
     */

    synchronized boolean observe(Session sender, boolean terminal, ByteBuffer data, long now) {
        boolean accepted = match != null && members.contains(sender) && match.seated(seats()) && match.observe(sender, terminal, data, now);
        // Stale or uncorroborated reports cannot silence another match.
        if (terminal && accepted) stopVoting("FINAL");

        return accepted;
    }

    /**
     * @param card Player declaration.
     * @return Whether the declared controls satisfy the room policy.
     */

    public boolean matches(PlayerCard card) {
        return policy.matches(card);
    }

    /** @return The original creator session id. */

    public int creator() {
        return creator;
    }

    /**
     * Writes the party as a party list shows it.
     * @return The code, the host's name, the players, the size limit and the description.
     */

    public OutputBuffer serializeListing() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeString(code);
        buffer.writeString(host.getName());
        buffer.writeUnsignedByte(getPlayers());
        buffer.writeUnsignedByte(size);
        buffer.writeString(description);

        return buffer;
    }

    /**
     * Writes the party as a party list shows it, followed by its advert.
     * @return The listing, then the advert's length short and its bytes.
     */

    public OutputBuffer serializeListingWithAdvert() {
        OutputBuffer buffer = serializeListing();
        appendAdvert(buffer);
        return buffer;
    }

    void appendAdvert(OutputBuffer buffer) {
        // One read, as the host may replace it meanwhile.
        byte[] bytes = advert;

        buffer.writeShort((short) bytes.length);
        buffer.writeBytes(bytes);
    }

    /**
     * Writes each member's stable slot, which stays the member's while it is in the party.
     * @return The member count, each member's id and slot, then the party's size.
     */

    public OutputBuffer serializeSlots() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeUnsignedByte(members.size());

        for (Session member : members) {
            buffer.writeInt(member.getId());
            buffer.writeUnsignedByte(slots.getOrDefault(member, 0));
        }

        // Newer readers learn the capacity here.
        buffer.writeUnsignedByte(getSize());

        return buffer;
    }

    /**
     * Writes a newcomer as the others hear of it.
     * @param member The newcomer.
     * @param withSlot Whether the reader takes its slot after the name.
     * @return The session id and name, then its slot for slot readers.
     */

    public OutputBuffer serializeJoined(Session member, boolean withSlot) {
        OutputBuffer buffer = member.serialize();

        // Shipped clients stop at the name.
        if (withSlot) buffer.writeUnsignedByte(getSlot(member));

        return buffer;
    }

    /**
     * Writes the party as a new member sees it.
     * @return The code, the host's id, the member count, each member, the description, then, once
     * either means something, the host's epoch and the ids of the members away.
     */

    public OutputBuffer serialize() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeString(code);
        buffer.writeInt(host.getId());
        buffer.writeUnsignedByte(members.size());

        for (Session member : members) buffer.append(member.serialize());

        buffer.writeString(description);

        List<Session> away = members.stream().filter(Session::isAway).toList();

        // Most parties have neither, and shipped clients stop at the description.
        if (epoch == 0 && away.isEmpty()) return buffer;

        buffer.writeInt(epoch);
        buffer.writeUnsignedByte(away.size());

        for (Session member : away) buffer.writeInt(member.getId());

        return buffer;
    }

    /**
     * One local player in the host settings accepted by the game relay. Team -1 means individual play.
     * @param session The console's session id.
     * @param local The local player index on that console.
     * @param slot The game slot the player fills.
     * @param team The player's team, or -1 for individual play.
     */

    public record Seat(int session, int local, int slot, int team) {
    }
}
