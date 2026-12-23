package com.openrac.server;

import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.identity.ServerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.server.party.Latency;
import com.openrac.server.moderation.Reports;
import com.openrac.server.moderation.Sanctions;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.socket.DatagramPacket;

import com.openrac.net.tls.ServerTls;
import com.openrac.net.packets.model.Admin;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.hub.Telemetry;
import com.openrac.net.limits.RateLimit;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.GameModeration;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.DataPacket;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.net.SecureDatagram;
import com.openrac.server.party.Party;
import com.openrac.server.relay.DropReason;
import com.openrac.server.relay.Outbox;
import com.openrac.server.relay.RelayFrame;
import com.openrac.server.relay.RelayStats;
import com.openrac.server.ui.UiHook;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.Log;

import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A player's connection after its greeting: the session id the server assigned, the display name
 * and the party it is in, if any. It also holds the token and address of its optional UDP link.
 */

public class Session {
    public final com.openrac.server.chat.Social social = new com.openrac.server.chat.Social();
    public final Latency latency = new Latency();
    public volatile boolean unlocked;
    public final Reports reports = new Reports();

    /** @return Whether the secure link negotiated in-game moderation. */

    public boolean adminProtocol() {
        return (extensions & NetworkConstants.EXT_ADMIN) != 0;
    }

    /** Send the same negotiated protocol range on login and resume. */
    public void greet() {
        HelloPacket reply = new HelloPacket(id);
        if (adminProtocol()) {
            reply.writeUnsignedByte(1);
            reply.writeShort((short) Constants.MIN_CLIENT_PROTOCOL);
            reply.writeShort((short) Constants.MAX_CLIENT_PROTOCOL);
        }
        send(reply);
        publishVoiceMute();
    }

    /** @return Whether the client speaks versioned admission. */
    public boolean filters() {
        return (extensions & NetworkConstants.EXT_FILTERS) != 0;
    }

    // Starts at 1 because 0 is the broadcast target.
    private static final AtomicInteger nextId = new AtomicInteger(1);

    // The token is all that ties a datagram to its session.
    private static final SecureRandom random = new SecureRandom();

    public final Telemetry metrics = new Telemetry();
    private volatile Admin.Limits limits = Admin.Limits.none;
    private final int id;
    private volatile String name;
    private int extensions;
    private volatile SecureDatagram datagrams;
    private volatile boolean voiceMuted;
    private boolean checksData;
    private boolean chat;
    private boolean loginRequired;
    private volatile PlayerCard card;
    private volatile String playerKey = "";
    private volatile String contactKey = "";
    private volatile String installId = "";
    private volatile Channel channel; // Replaced when the player resumes.

    // Read from other members' threads, written under the party lock.
    private volatile Party party;

    private volatile long accountId; // The hub's account behind the player, 0 for none.

    private final long token = random.nextLong(); // Proves a datagram came from this session's client.
    private final long resumeToken = random.nextLong(); // Proves a RESUME came from this session's client.
    private final RateLimit stateLimit = new RateLimit(Constants.DATA_BURST, Constants.DATA_PER_SECOND); // Datagram loop only.

    private volatile InetSocketAddress udpAddress; // Null until a valid datagram arrives.
    private volatile long udpHeard; // System.nanoTime() of the last valid datagram.

    private boolean reconnect;

    /** Remember that the original offer went out over authenticated TLS. */
    public void allowReconnect() {
        reconnect = true;
    }

    /** @return Whether this session negotiated a TLS-only token rebind. */
    public boolean reconnects() {
        return reconnect;
    }

    private final boolean resumes; // This client comes back with RESUME.
    private final boolean readsSlots; // This client understands SLOTS.
    private final boolean keepsAlive; // This client sends TIME every few seconds.
    private volatile boolean away; // Its connection dropped and its slot waits for it.
    private volatile long awayAt; // Clock.now() of the drop.
    private final AtomicLong activity = new AtomicLong();
    private volatile long loads;

    /** @return The number of map loads announced on this session. */
    public long loads() {
        return loads;
    }

    /** @return A change counter for traffic outside the data check. */
    public long activity() {
        return activity.get();
    }

    /** Records a check packet without counting it as other traffic. */
    public void touchCheck() {
        heardAt = Clock.now();
    }

    private volatile long heardAt = Clock.now(); // Clock.now() of the last packet or datagram.

    private volatile String uiFamily; // The family whose screens it last asked for.
    private volatile int uiSchema; // The newest description schema it reads.
    private final UiHook.Calls uiCalls = new UiHook.Calls();

    // What HELLO's optional end says the client plays.
    private volatile int protocol; // The relay protocol, 0 for a client that does not say.
    private volatile String build = ""; // Logged only.
    private volatile DiscRegion region = DiscRegion.UNKNOWN;
    private volatile int width; // The widest room its game shows, 0 for unsaid.

    private volatile int players = 1; // Game slots its console fills, as its last party request said.
    private volatile long loadingUntil; // Clock.now() until which silence is a map load, not a drop.

    private final RateLimit relayLimit = new RateLimit(Constants.RELAY_BURST, Constants.RELAY_PER_SECOND);
    private final RateLimit relayFloodLimit = new RateLimit(Constants.RELAY_FLOOD_BURST, Constants.RELAY_FLOOD_PER_SECOND);
    private final RateLimit relayBytesLimit = new RateLimit(Constants.RELAY_BYTES_BURST, Constants.RELAY_BYTES_PER_SECOND);
    private final RelayStats stats = new RelayStats();
    private volatile Outbox outbox; // Replaced with the channel.

    /**
     * Creates a session with the next free id.
     * @param channel The connection's channel.
     * @param name The player's display name.
     * @param resumes Whether the client said it comes back with RESUME.
     * @param readsSlots Whether the client said it reads SLOTS.
     * @param keepsAlive Whether the client said it sends TIME every few seconds.
     */

    public Session(Channel channel, String name, boolean resumes, boolean readsSlots, boolean keepsAlive) {
        this.id = nextId.getAndIncrement();
        Integer handshake = channel.attr(ServerTls.handshakeMillis).get();
        if (handshake != null) metrics.rtt = handshake;
        this.name = name;
        this.channel = channel;
        this.resumes = resumes;
        this.readsSlots = readsSlots;
        this.keepsAlive = keepsAlive;
        this.outbox = new Outbox(channel, this);
    }

    /**
     * Spends the same movement and aggregate budgets on the TCP and authenticated UDP loops.
     * @param frame One relay, before the party checks its contents.
     * @return The reason to refuse it, or null when within budget.
     */

    public synchronized DropReason limitRelay(RelayFrame frame) {
        // Every relay counts against the shared flood budgets.
        if (!relayFloodLimit.take() || !relayBytesLimit.take(frame.getLength())) return DropReason.FLOOD;
        // Only replaceable movement has its own tighter rate.
        if (frame.isReplaceable() && !relayLimit.take()) return DropReason.RATE;

        return null;
    }

    /**
     * Turns chat on for a client that negotiated it.
     * @param loginRequired Whether the negotiated challenge must finish before chat.
     */

    public void enableChat(boolean loginRequired) {
        chat = true;
        this.loginRequired = loginRequired;
    }

    /**
     * Enables integrity challenges when the client advertised them during HELLO.
     */

    public void enableDataChecks() {
        checksData = true;
    }

    /**
     * Writes and flushes a packet to this session's connection.
     * @param packet The packet to send.
     */

    public void send(OutgoingPacket packet) {
        // Nothing reaches a connection that has gone.
        if (away) return;

        channel.writeAndFlush(packet);
    }

    /**
     * Relays a member's frame to this session, holding stale movement while its connection does
     * not read.
     * @param frame The frame.
     */

    public void relay(RelayFrame frame) {
        // Nothing reaches a connection that has gone.
        if (away) {
            stats.drop(DropReason.AWAY, frame, this);
            return;
        }

        outbox.submit(frame);
    }

    /**
     * Sends game state over UDP once this session has bound an address, otherwise over TCP.
     * @param udp The server's datagram channel.
     * @param datagram The encoded STATE datagram.
     * @param fallback The same state as a data packet.
     */

    public void sendState(Channel udp, byte[] datagram, DataPacket fallback) {
        InetSocketAddress address = udpAddress;

        // Blocked UDP never binds, and a quiet one may have broken.
        if (address == null || System.nanoTime() - udpHeard > Constants.UDP_TIMEOUT_SECONDS * 1_000_000_000L) {
            metrics.fallback.increment();
            send(fallback);
            return;
        }

        metrics.udp.increment();
        udp.writeAndFlush(new DatagramPacket(Unpooled.wrappedBuffer(datagram), address));
    }

    /**
     * Binds the server-selected name and verified identity.
     * @param name Public label.
     * @param playerKey Stable account key or empty for guests.
     * @param installId Scoped installation id.
     * @param accountId Existing stats account or zero.
     */

    public void identify(String name, String playerKey, String installId, long accountId) {
        this.name = name;
        this.playerKey = playerKey;
        contactKey = playerKey;
        if (playerKey.isEmpty() && accountId == 0 && PlayerKeys.valid(installId)) {
            ServerKey service = ServerKeys.forChannel(channel);
            if (service != null) contactKey = PlayerKeys.hash("openrac-guest-block-v1:" + service.publicKey() + ":" + installId);
        }
        this.installId = installId;
        this.accountId = accountId;
        if (!refreshLimits()) close();
    }

    /**
     * Marks the connection gone, keeping the session for its client to come back to.
     * @param now The time of the drop, as Clock.now().
     */

    public void markAway(long now) {
        away = true;
        awayAt = now;
    }

    /**
     * Moves the session to a new connection, which starts out on TCP.
     * @param channel The connection that proved it holds this session.
     * @return The connection it had.
     */

    public Channel rebind(Channel channel) {
        Channel old = this.channel;

        datagrams = null;
        this.channel = channel;
        outbox = new Outbox(channel, this);
        udpAddress = null;
        away = false;
        heardAt = Clock.now();

        return old;
    }

    /**
     * Notes that something came from the client.
     */

    public void touch() {
        activity.incrementAndGet();
        touchCheck();
    }

    /**
     * Closes the connection of a client that went quiet.
     */

    public void close() {
        channel.close();
    }

    /** @return Whether this session may remain after a policy change. */

    public boolean refreshLimits() {
        Admin.Limits before = limits;
        limits = Sanctions.refresh(this, before, RegionAdmin.policy().limits(accountId, playerKey, installId, channel.remoteAddress()));
        if (limits.voice() != before.voice()) publishVoiceMute();
        // An unchanged policy refresh has no new sanctions to report.
        if (!before.equals(limits))
            Log.info("Sanctions session=" + id + " banned=" + limits.banned() + " chatMuted=" + chatMuted() + " voiceMuted=" + voiceMuted() + ".");
        return !limits.banned();
    }

    /** @return Whether the current mute covers both chat formats. */

    public boolean chatMuted() {
        Party room = party;
        return limits.chat() > System.currentTimeMillis() || room != null && room.muted(this, false);
    }

    /** @return A point-in-time projection without resume or datagram credentials. */

    public Admin.Member snapshot() {
        Party room = party;
        SecureDatagram secure = datagrams;
        long now = System.nanoTime();
        boolean udp = secure != null && secure.confirmed(now) || udpAddress != null && now - udpHeard < Constants.UDP_TIMEOUT_SECONDS * 1_000_000_000L;
        return new Admin.Member(id, accountId, name, Admin.address(channel.remoteAddress()), playerKey, metrics.version, build, region, metrics.mods,
                room == null ? "" : room.getCode(), metrics.since, metrics.roomSince, metrics.rtt, metrics.jitter, udp, metrics.udp.sum(),
                metrics.fallback.sum(), stats.totalIn.sum(), stats.totalOut.sum(), stats.losses(), metrics.integrity, metrics.voice.sum(), metrics.chat.sum(),
                metrics.pings.sum(), away);
    }

    /**
     * @param channel A connection.
     * @return Whether the session is on that connection.
     */

    public boolean isOn(Channel channel) {
        return this.channel == channel;
    }

    /**
     * @return The connection this session is on.
     */

    public Channel getChannel() {
        return channel;
    }

    /**
     * @param now The time, as Clock.now().
     * @return Whether the client said it is loading and may be silent until later.
     */

    public boolean isLoading(long now) {
        return now < loadingUntil;
    }

    /**
     * @return Whether the client comes back with RESUME.
     */

    public boolean resumes() {
        return resumes;
    }

    /**
     * @return Whether the client reads SLOTS.
     */

    public boolean canReadSlots() {
        return readsSlots;
    }

    /**
     * @return Whether the client sends TIME every few seconds.
     */

    public boolean hasKeepAlive() {
        return keepsAlive;
    }

    /**
     * @return Whether the connection dropped and the slot waits.
     */

    public boolean isAway() {
        return away;
    }

    /**
     * @return When the connection dropped, as Clock.now().
     */

    public long getAwayAt() {
        return awayAt;
    }

    /**
     * @return When the client was last heard from, as Clock.now().
     */

    public long getHeardAt() {
        return heardAt;
    }

    /**
     * @return The secret token that takes this session back.
     */

    public long getResumeToken() {
        return resumeToken;
    }

    /**
     * @return The session id.
     */

    public int getId() {
        return id;
    }

    /**
     * @return Capabilities requested on this connection.
     */

    public int extensions() {
        return extensions;
    }

    /**
     * @return The current traffic keys and UDP loop state, independent of legacy STATE.
     */

    public SecureDatagram datagrams() {
        return datagrams;
    }

    /**
     * @return Whether the server should discard this member's microphone packets.
     */

    public boolean voiceMuted() {
        Party room = party;
        return voiceMuted || limits.voice() > System.currentTimeMillis() || room != null && room.muted(this, true);
    }

    /**
     * @return Whether this client negotiated chat and completed login.
     */

    public boolean canChat() {
        return chat && (!loginRequired || !installId.isEmpty());
    }

    /**
     * @return Full card for local policy, including hidden fields.
     */

    public PlayerCard card() {
        return card;
    }

    /** @return The offer bit acknowledging personalized Quick Match listings. */
    public int quickOffer() {
        return filters() && (extensions() & NetworkConstants.EXT_QUICK_MATCH) != 0 ? NetworkConstants.OFFER_QUICK_MATCH : 0;
    }

    /**
     * @return Whether the client understands the integrity exchange.
     */

    public boolean checksData() {
        return checksData;
    }

    /**
     * @return Stable identity for account bans and sessions.
     */

    public String getPlayerKey() {
        return playerKey;
    }

    /** @return The public block identifier. Only a verified player key can grant rights. */
    public String getContactKey() {
        return contactKey;
    }

    /**
     * @return Per-server device ban identifier.
     */

    public String getInstallId() {
        return installId;
    }

    /**
     * @return The player's display name.
     */

    public String getName() {
        return name;
    }

    /**
     * @return The party this session is in, or null.
     */

    public Party getParty() {
        return party;
    }

    /**
     * @return The hub's account the player proved it holds, 0 for none.
     */

    public long getAccountId() {
        return accountId;
    }

    /**
     * @return The secret token the client puts in each datagram.
     */

    public long getToken() {
        return token;
    }

    /**
     * @return The limit on game state arriving over UDP.
     */

    public RateLimit getStateLimit() {
        return stateLimit;
    }

    /**
     * @return Where this session's datagrams come from, or null.
     */

    public InetSocketAddress getUdpAddress() {
        return udpAddress;
    }

    /**
     * @return The relay protocol the client speaks, 0 for one that did not say.
     */

    public int getProtocol() {
        return protocol;
    }

    /**
     * @return The client's build, empty for one that did not say.
     */

    public String getBuild() {
        return build;
    }

    /**
     * @return The disc the client plays.
     */

    public DiscRegion getRegion() {
        return region;
    }

    /**
     * @return The widest room the client's game shows, 0 for one that did not say.
     */

    public int getWidth() {
        return width;
    }

    /**
     * @return How many game slots the client's console fills.
     */

    public int getPlayers() {
        return players;
    }

    /**
     * @return This session's relay counters.
     */

    public RelayStats getStats() {
        return stats;
    }

    /**
     * @return The relay queue of the connection this session is on.
     */

    public Outbox getOutbox() {
        return outbox;
    }

    /**
     * @return The family whose UI description this session last asked for, or null.
     */

    public String getUiFamily() {
        return uiFamily;
    }

    /**
     * @return The newest UI description schema this session's client reads.
     */

    public int getUiSchema() {
        return uiSchema;
    }

    /**
     * @return The questions about this session waiting for the host's own program.
     */

    public UiHook.Calls getUiCalls() {
        return uiCalls;
    }

    /**
     * Sets the party this session is in.
     * @param party The party, or null when it leaves one.
     */

    public void setParty(Party party) {
        // Retain the departing room until its leave has been recorded.
        if (this.party != null) Telemetry.event(Admin.Kind.LEAVE, this, this.party, "LEFT", 0);

        boolean previousMute = this.party != null && this.party.muted(this, true);
        this.party = party;
        if (previousMute || party != null && party.muted(this, true)) publishVoiceMute();
        metrics.roomSince = System.currentTimeMillis();
        if (party != null) Telemetry.event(Admin.Kind.JOIN, this, party, "JOINED", 0);
    }

    /**
     * @param accountId The account the hub vouched for.
     */

    public void setAccountId(long accountId) {
        this.accountId = accountId;
    }

    /**
     * @param bits Client capabilities offered on a TLS login.
     */

    public void setExtensions(int bits) {
        extensions = bits;
    }

    /**
     * @param link Fresh traffic keys, or null when this TLS connection ends.
     */

    public void setDatagrams(SecureDatagram link) {
        datagrams = link;
    }

    /**
     * @param muted Whether the operator disabled this sender, independent of text chat.
     */

    public void setVoiceMuted(boolean muted) {
        voiceMuted = muted;
        publishVoiceMute();
    }

    /** Send the effective voice deadline on the reliable channel, including early lifts. */
    public void publishVoiceMute() {
        if (!adminProtocol() || (extensions & NetworkConstants.EXT_VOICE_MUTE) == 0) return;
        Party room = party;
        long until = limits.voice();
        boolean indefinite = voiceMuted || until == Long.MAX_VALUE || room != null && room.muted(this, true);
        int seconds = indefinite ? -1 : (int)Math.clamp((until - System.currentTimeMillis() + 999) / 1000, 0, Integer.MAX_VALUE);
        OutgoingPacket state = new OutgoingPacket(Packets.GAME_ADMIN.ordinal(), GameModeration.Command.VOICE_MUTE.ordinal());
        state.writeInt(seconds);
        send(state);
    }

    /**
     * @param card Last validated declaration.
     */

    public void setCard(PlayerCard card) {
        this.card = card;
    }

    /**
     * Notes what the client plays, from the optional end of its HELLO.
     * @param protocol The relay protocol.
     * @param build The build, logged only.
     * @param region The disc.
     * @param width The widest room its game shows, 0 for not said.
     */

    public void setClient(int protocol, String build, DiscRegion region, int width) {
        this.protocol = protocol;
        this.build = build;
        this.region = region;
        this.width = width;
    }

    /**
     * @param players How many game slots the client's console fills.
     */

    public void setPlayers(int players) {
        this.players = players;
    }

    /**
     * @param until Clock.now() until which silence is a map load, 0 for none.
     */

    public void setLoadingUntil(long until) {
        if (until > 0) loads++;
        this.loadingUntil = until;
    }

    /**
     * Sets where datagrams for this session go.
     * @param udpAddress The address its last valid datagram came from.
     * @param heard When that datagram arrived, as System.nanoTime().
     */

    public void setUdpAddress(InetSocketAddress udpAddress, long heard) {
        this.udpAddress = udpAddress;
        this.udpHeard = heard;
    }

    /**
     * @param uiFamily The family whose UI description this session asked for.
     * @param uiSchema The newest description schema its client reads.
     */

    public void setUi(String uiFamily, int uiSchema) {
        this.uiSchema = uiSchema;
        this.uiFamily = uiFamily;
    }

    /**
     * Notes a valid datagram from the bound address, keeping UDP in use.
     * @param heard When it arrived, as System.nanoTime().
     */

    public void heard(long heard) {
        this.udpHeard = heard;
    }

    /**
     * Writes the session as party members see it.
     * @return The session id followed by the display name.
     */

    public OutputBuffer serialize() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeInt(id);
        buffer.writeString(name);

        return buffer;
    }
}
