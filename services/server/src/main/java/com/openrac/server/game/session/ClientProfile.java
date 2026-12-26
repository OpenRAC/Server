package com.openrac.server.game.session;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.system.constants.CapabilityConstants;

/**
 * What a player's client said it is and can do: the relay protocol, build, disc and room width of
 * its HELLO, and the extensions it negotiated. The connection's loop writes it before the session
 * is shared, and a resume again under the party controller's lock.
 */

public final class ClientProfile {
    private final boolean resumes; // This client comes back with RESUME.
    private final boolean readsSlots; // This client understands SLOTS.
    private final boolean keepsAlive; // This client sends TIME every few seconds.

    private final SessionMaps maps = new SessionMaps();

    private int extensions;
    private boolean checksData;
    private boolean chat;
    private boolean loginRequired;
    private boolean reconnects;

    // What HELLO's optional end says the client plays.
    private volatile OnlineGame game = OnlineGame.UP_YOUR_ARSENAL; // Clients whose version names none are older than Deadlocked's.
    private volatile int protocol; // The relay protocol, 0 for a client that does not say.
    private volatile String build = ""; // Logged only.
    private volatile DiscRegion region = DiscRegion.UNKNOWN;
    private volatile int width; // The widest room its game shows, 0 for unsaid.
    private volatile int players = 1; // Game slots its console fills, as its last party request said.
    private volatile Session owner; // The player whose console runs this bot, null for a player.

    /**
     * Notes the abilities of the greeting's first flags.
     * @param resumes Whether the client said it comes back with RESUME.
     * @param readsSlots Whether the client said it reads SLOTS.
     * @param keepsAlive Whether the client said it sends TIME every few seconds.
     */

    ClientProfile(boolean resumes, boolean readsSlots, boolean keepsAlive) {
        this.resumes = resumes;
        this.readsSlots = readsSlots;
        this.keepsAlive = keepsAlive;
    }

    /**
     * Notes what the client plays, from the optional end of its HELLO.
     * @param protocol The relay protocol.
     * @param build The build, logged only.
     * @param region The disc.
     * @param width The widest room its game shows, 0 for not said.
     */

    public void describe(int protocol, String build, DiscRegion region, int width) {
        this.protocol = protocol;
        this.build = build;
        this.region = region;
        this.width = width;
    }

    /**
     * Notes the game whose lobby, invitations and rooms the client belongs to.
     * @param version The version it prints, which starts with the game's name.
     */

    public void play(String version) {
        OnlineGame named = OnlineGame.find(version);

        // The other ports print a bare version number.
        if (named != null) game = named;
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
     * Remembers that the original offer went out over authenticated TLS.
     */

    public void allowReconnect() {
        reconnects = true;
    }

    /**
     * @param extension An extension bit of HELLO.
     * @return Whether the client negotiated it.
     */

    public boolean hasExtension(int extension) {
        return (extensions & extension) != 0;
    }

    /**
     * @param loggedIn Whether the player's login gave the session a device id.
     * @return Whether this client negotiated chat, and completed login where one is needed.
     */

    boolean canChat(boolean loggedIn) {
        return chat && (!loginRequired || loggedIn);
    }

    /**
     * @return The game it plays online.
     */

    public OnlineGame getGame() {
        return game;
    }

    /**
     * @return What the client said it plays, as log lines name it.
     */

    public String getLabel() {
        // Older clients send no build.
        return "protocol " + protocol + ", " + region + ", build " + (build.isEmpty() ? "unknown" : build);
    }

    /**
     * @return Whether the client understands SLOTS.
     */

    public boolean canReadSlots() {
        return readsSlots;
    }

    /**
     * @return Whether the client comes back with RESUME. A dropped bot is started anew.
     */

    public boolean canResume() {
        return resumes && !isBot();
    }

    /**
     * @return Whether this session negotiated a TLS-only token rebind.
     */

    public boolean canReconnect() {
        return reconnects;
    }

    /**
     * @return Whether the client sends TIME every few seconds.
     */

    public boolean hasKeepAlive() {
        return keepsAlive;
    }

    /**
     * @return Whether this client can receive named rooms and whispers.
     */

    public boolean hasRooms() {
        return hasExtension(CapabilityConstants.EXT_ROOMS);
    }

    /**
     * @return Whether the client reads custom maps and was offered this server's.
     */

    public boolean hasMaps() {
        return hasExtension(CapabilityConstants.EXT_MAPS) && maps.isOpen();
    }

    /**
     * @return Whether the client can enter a running match, and play on when others do.
     */

    public boolean canJoinLate() {
        return hasExtension(CapabilityConstants.EXT_LATE_JOIN);
    }

    /**
     * @return Whether this is a bot that a player's console runs.
     */

    public boolean isBot() {
        return owner != null;
    }

    /**
     * @return The player whose console runs this bot, or null for a player.
     */

    public Session getOwner() {
        return owner;
    }

    /**
     * @return The player's ticket, offer and download of custom maps.
     */

    public SessionMaps getMaps() {
        return maps;
    }

    /**
     * @return Whether the client takes part in the integrity exchange. Bots would be extra votes of
     * their owner.
     */

    public boolean hasDataChecks() {
        return checksData && !isBot();
    }

    /**
     * @return The offer bit acknowledging personalized Quick Match listings.
     */

    public int getQuickMatchOffer() {
        // The suitable-host flag lives in the versioned listing.
        return hasExtension(CapabilityConstants.EXT_FILTERS) && hasExtension(CapabilityConstants.EXT_QUICK_MATCH) ? CapabilityConstants.OFFER_QUICK_MATCH : 0;
    }

    /**
     * @return Capabilities requested on this connection.
     */

    public int getExtensions() {
        return extensions;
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
     * @param extensions Client capabilities offered on a TLS login.
     */

    public void setExtensions(int extensions) {
        this.extensions = extensions;
    }

    /**
     * @param owner The player whose console runs this bot.
     */

    public void setOwner(Session owner) {
        this.owner = owner;
    }

    /**
     * @param players How many game slots the client's console fills.
     */

    public void setPlayers(int players) {
        this.players = players;
    }
}
