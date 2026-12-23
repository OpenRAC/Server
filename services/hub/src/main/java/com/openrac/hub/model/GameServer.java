package com.openrac.hub.model;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.menus.UiMenu;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.model.servers.ServerDetails;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.MenuConstants;
import com.openrac.hub.system.constants.ServerConstants;

import java.nio.charset.StandardCharsets;

/**
 * A game server the hub lists: it runs lobbies and game rooms in one region, and players connect
 * to it after the hub. Its own connection carries its heartbeat, and the hub drops it when that
 * connection closes or goes quiet.
 */

public final class GameServer {
    private final int id;
    private final Channel channel;

    private final String region; // A Regions code.
    private final String name; // Empty: clients show the region alone.
    private final String host; // Empty: the address the player reached the hub on.
    private final int port;

    // Its event loop writes these, the sweeper and list read them.
    private volatile String version = "";
    private volatile int capabilities;
    private volatile boolean official;
    private volatile long reported; // In Unix milliseconds.
    private volatile ServerReport report;
    private volatile UiMenus menus;
    private volatile int players;
    private volatile int parties;
    private volatile ServerDetails details;
    private volatile long heardAt; // Clock.now() of the last registration or status.

    /**
     * Creates a listed server.
     * @param id Its id in the hub's list.
     * @param channel Its connection to the hub.
     * @param region The code of the region players pick it by, such as "US".
     * @param name Its own name, which tells one region's servers apart, empty for none.
     * @param host The address players reach it on, empty for the hub's.
     * @param port Its game port.
     * @param players How many players it has.
     * @param now The time of registration, as Clock.now().
     */

    public GameServer(int id, Channel channel, String region, String name, String host, int port, int players, long now) {
        this.id = id;
        this.channel = channel;
        this.region = region;
        this.name = name;
        this.host = host;
        this.port = port;
        this.players = players;
        this.heardAt = now;
    }

    /**
     * Closes the server's connection, which takes it off the list.
     */

    public void close() {
        channel.close();
    }

    /**
     * Records what the registration agreed on.
     * @param version Release advertised by the server.
     * @param capabilities Extensions negotiated over TLS.
     * @param official Whether the hub verified the operator credential.
     */

    public void negotiate(String version, int capabilities, boolean official) {
        this.version = version;
        this.capabilities = capabilities;
        this.official = official;
    }

    /**
     * Takes the server's own menus.
     * @param publication One snapshot per negotiated registration.
     */

    public void publishMenus(UiMenus publication) {
        // Repeated snapshots must not compete with live telemetry.
        if (!hasCapability(AdminConstants.UI_DESCRIPTIONS) || menus != null || publication.items().size() > AdminConstants.MAX_MENUS)
            throw new IllegalArgumentException("Invalid menu publication.");

        for (UiMenu menu : publication.items()) {
            // Only bounded public descriptions may reach the API validator.
            if (!isPublic(menu)) throw new IllegalArgumentException("Invalid menu metadata.");
        }

        menus = publication;
    }

    /**
     * @param menu One menu file.
     * @return Whether its description is bounded and well-formed.
     */

    private static boolean isPublic(UiMenu menu) {
        return menu.family().matches(ServerConstants.MENU_FAMILY_PATTERN) && menu.source().matches(ServerConstants.MENU_SOURCE_PATTERN)
                && menu.validation().matches(ServerConstants.MENU_VALIDATION_PATTERN) && menu.revision() >= 0
                && menu.json().getBytes(StandardCharsets.UTF_8).length <= MenuConstants.MAX_UI_LENGTH;
    }

    /**
     * @return A snapshot for authenticated operators.
     */

    public ServerSnapshot createSnapshot() {
        return new ServerSnapshot(id, name, region, host, port, version, capabilities, official, players, parties, reported, report);
    }

    /**
     * @return Its id in the hub's list.
     */

    public int getId() {
        return id;
    }

    /**
     * @return The channel that owns this registration.
     */

    public Channel getChannel() {
        return channel;
    }

    /**
     * @return The region players pick it by.
     */

    public String getRegion() {
        return region;
    }

    /**
     * @return Its own name, which tells one region's servers apart.
     */

    public String getName() {
        return name;
    }

    /**
     * @return The registration's publication, or null until it arrives.
     */

    public UiMenus getMenus() {
        return menus;
    }

    /**
     * @param now The time, as Clock.now().
     * @return How long the server has been silent, in milliseconds.
     */

    public long getSilence(long now) {
        return now - heardAt;
    }

    /**
     * @return Whether the hub verified it as its operator's.
     */

    public boolean isOfficial() {
        return official;
    }

    /**
     * @param capability One of the registration bits.
     * @return Whether the server negotiated it.
     */

    public boolean hasCapability(int capability) {
        return (capabilities & capability) != 0;
    }

    /**
     * @param report The latest validated heartbeat, without historical events.
     */

    public void setReport(ServerReport report) {
        this.report = report;
        this.reported = System.currentTimeMillis();
    }

    /**
     * Takes a heartbeat.
     * @param players How many players it has now.
     * @param parties How many parties it runs now.
     * @param now The time, as Clock.now().
     * @return Whether either count changed.
     */

    public boolean setStatus(int players, int parties, long now) {
        boolean changed = players != this.players || parties != this.parties;

        this.players = players;
        this.parties = parties;
        this.heardAt = now;

        return changed;
    }

    /**
     * Takes the server's public details.
     * @param details The details, or null from a server that sends none.
     * @return Whether they changed.
     */

    public boolean setDetails(ServerDetails details) {
        // An older server's heartbeat changes nothing here.
        if (details == null || details.equals(this.details)) return false;

        this.details = details;

        return true;
    }

    /**
     * Writes the server as the REGIONS list shows it.
     * @return Its region, host, port and players.
     */

    public OutputBuffer serializeRegion() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeString(region);
        buffer.writeString(host);
        buffer.writeInt(port);
        buffer.writeInt(players);

        return buffer;
    }

    /**
     * Writes the counts a SERVERS CHANGED carries.
     * @return Its id, players and parties.
     */

    public OutputBuffer serializeCounts() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeInt(id);
        buffer.writeInt(players);
        buffer.writeInt(parties);

        return buffer;
    }

    /**
     * Writes a SERVERS CHANGED for a client that reads details too.
     * @return Its counts, then its details once it sent any.
     */

    public OutputBuffer serializeChange() {
        return appendDetails(serializeCounts());
    }

    /**
     * Writes a SERVERS ADDED for a client that reads details too.
     * @return The server, then its details once it sent any.
     */

    public OutputBuffer serializeListing() {
        return appendDetails(serialize());
    }

    /**
     * @param buffer The original frame.
     * @return The same buffer with the details behind it.
     */

    private OutputBuffer appendDetails(OutputBuffer buffer) {
        // An older server has none.
        if (details != null) details.write(buffer);

        return buffer;
    }

    /**
     * Writes the server as a SERVERS ADDED describes it.
     * @return Its id, region, name, host, port, players and parties.
     */

    public OutputBuffer serialize() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeInt(id);
        buffer.writeString(region);
        buffer.writeString(name);
        buffer.writeString(host);
        buffer.writeInt(port);
        buffer.writeInt(players);
        buffer.writeInt(parties);

        return buffer;
    }
}
