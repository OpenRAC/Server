package com.openrac.hub.servers;

import io.netty.channel.Channel;

import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.model.ServerDetails;

/**
 * A game server the hub lists: it runs lobbies and game rooms in one region, and players connect
 * to it after the hub. Its own connection carries its heartbeat, and the hub drops it when that
 * connection closes or goes quiet.
 */

public class GameServer {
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
    private volatile long reported;
    private volatile Admin.Report report;
    private volatile Admin.Menus menus;
    private volatile int players;
    private volatile int parties;
    private volatile ServerDetails details;

    boolean updateDetails(ServerDetails sample) {
        if (sample == null || sample.equals(details)) return false;
        details = sample;
        return true;
    }

    OutputBuffer listing(boolean added) {
        OutputBuffer buffer = added ? serialize() : serializeCounts();
        if (details != null) details.write(buffer);
        return buffer;
    }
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
     * Sends a packet down the server's connection.
     * @param packet The packet to send.
     */

    public void send(OutgoingPacket packet) {
        channel.writeAndFlush(packet);
    }

    /**
     * Closes the server's connection, which takes it off the list.
     */

    public void close() {
        channel.close();
    }

    /**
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
     * @param sample Latest validated heartbeat, without historical events.
     */

    public void report(Admin.Report sample) {
        report = sample;
        reported = System.currentTimeMillis();
    }

    /**
     * @param publication One snapshot per negotiated registration.
     */

    public void publish(Admin.Menus publication) {
        // Repeated snapshots must not compete with live telemetry.
        if ((capabilities & Admin.UI_DESCRIPTIONS) == 0 || menus != null || publication.items().size() > Admin.MAX_MENUS)
            throw new IllegalArgumentException("Invalid menu publication.");

        for (Admin.Menu menu : publication.items()) {
            // Only bounded public descriptions may reach the API validator.
            if (!menu.family().matches("[A-Za-z0-9_-]{1,32}") || !menu.source().matches("BUILTIN|FILE")
                    || !menu.validation().matches("VALID|INVALID") || menu.revision() < 0
                    || menu.json().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > com.openrac.net.NetworkConstants.MAX_UI_LENGTH)
                throw new IllegalArgumentException("Invalid menu metadata.");
        }
        menus = publication;
    }

    /** @return The registration's publication, or null until it arrives. */

    public Admin.Menus getMenus() {
        return menus;
    }

    /** @return The channel that owns this registration. */

    public Channel getChannel() {
        return channel;
    }

    /** @return Negotiated extensions for this connection. */

    public int getCapabilities() {
        return capabilities;
    }

    /** @return A snapshot for authenticated operators. */

    public Admin.Server snapshot() {
        return new Admin.Server(id, name, region, host, port, version, capabilities, official, players, parties, reported, report);
    }

    /**
     * @return Its id in the hub's list.
     */

    public int getId() {
        return id;
    }

    /**
     * @return Its own name, which tells one region's servers apart.
     */

    public String getName() {
        return name;
    }

    /**
     * @return The region players pick it by.
     */

    public String getRegion() {
        return region;
    }

    /**
     * @param now The time, as Clock.now().
     * @return How long the server has been silent, in milliseconds.
     */

    public long getSilence(long now) {
        return now - heardAt;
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
