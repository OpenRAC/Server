package com.openrac.server.net;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What one run of {@link MovementLoad} plays: the rooms, the line every player has and the server
 * they play on.
 * @param rooms How many rooms play at once.
 * @param players Players in each room.
 * @param width Slots of each room.
 * @param speakers Players of each room who talk.
 * @param warmup Seconds before that, for the server's compiler and the paths over UDP.
 * @param seconds How long is measured.
 * @param compact Whether movement travels in its short form.
 * @param near How many others matter to a player, whose movement he wants at the full rate.
 * @param line Everybody's line.
 * @param bad The line of the second player of each room, or null when it is like the others.
 * @param hitch How much longer everybody's line takes for a while in the warmup, and how long that lasts.
 * @param kilobits What each player's line carries a second in each direction, or zero for any amount.
 * @param seed Where the random numbers start.
 * @param movement A recording to play, or null for made up movement.
 * @param jar A server jar to start, or null for the one of this checkout.
 * @param processors Processors the started server may use.
 * @param server A running server on this network, or null to start one.
 * @param certificate That server's certificate.
 * @param first The number of the first bot, which keeps the names of two processes apart.
 * @param output Where the results go as JSON, or null.
 */

record LoadPlan(int rooms, int players, int width, int speakers, int warmup, int seconds, boolean compact, int near,
        LoadLine line, LoadLine bad, LoadHitch hitch, int kilobits, long seed, Path movement,
        Path jar, int processors, InetSocketAddress server, Path certificate, int first, Path output) {
    private static final Set<String> names = Set.of("rooms", "players", "width", "speakers", "warmup", "seconds", "compact", "near",
            "line", "bad", "hitch", "kilobits", "seed", "movement", "jar", "processors", "server", "certificate", "first", "output");

    /**
     * Reads a plan from the command line.
     * @param args Pairs of a name and a value, such as {@code players=24}.
     * @return The plan.
     * @throws UnknownHostException If the server's name has no address.
     */

    static LoadPlan parse(String[] args) throws UnknownHostException {
        Map<String, String> values = new HashMap<>();

        for (String arg : args) {
            String[] pair = arg.split("=", 2);

            // A misspelt name would run something else than was asked for.
            if (pair.length != 2 || !names.contains(pair[0])) throw new IllegalArgumentException("Unknown option " + arg + ", known are " + names + ".");

            values.put(pair[0], pair[1]);
        }

        int players = getNumber(values, "players", 24);
        // Retail's rooms end at eight.
        int width = Integer.parseInt(values.getOrDefault("width", players > 8 ? "24" : "8"));

        // The generator knows no other sizes.
        if (players < 2 || players > width || width > 24) throw new IllegalArgumentException("Use 2 to 24 players in rooms no smaller than that.");

        LoadLine line = LoadLine.parse(values.getOrDefault("line", "0,0,0"));
        LoadLine bad = values.containsKey("bad") ? LoadLine.parse(values.get("bad")) : null;
        LoadHitch hitch = LoadHitch.parse(values.getOrDefault("hitch", "0,0"));

        return new LoadPlan(getNumber(values, "rooms", 1), players, width, getNumber(values, "speakers", 0),
                getNumber(values, "warmup", 5), getNumber(values, "seconds", 20),
                Boolean.parseBoolean(values.get("compact")), getNumber(values, "near", 23),
                line, bad, hitch, getNumber(values, "kilobits", 0), Long.parseLong(values.getOrDefault("seed", "1")), getPath(values, "movement"),
                getPath(values, "jar"), getNumber(values, "processors", 4), getServer(values.get("server")), getPath(values, "certificate"),
                getNumber(values, "first", 1), getPath(values, "output"));
    }

    /**
     * @param values The options given.
     * @param name The option.
     * @param usual What it is when nobody says.
     * @return The number it names.
     */

    private static int getNumber(Map<String, String> values, String name, int usual) {
        return values.containsKey(name) ? Integer.parseInt(values.get(name)) : usual;
    }

    /**
     * @param values The options given.
     * @param name The option.
     * @return The file it names, or null.
     */

    private static Path getPath(Map<String, String> values, String name) {
        return values.containsKey(name) ? Path.of(values.get(name)) : null;
    }

    /**
     * Reads the address of a running server. Only this machine's own networks are allowed, as a
     * load test has no business on a server others play on.
     * @param value A host and a port, or null.
     * @return The address, or null.
     * @throws UnknownHostException If the name has no address.
     */

    private static InetSocketAddress getServer(String value) throws UnknownHostException {
        // Without one the run starts its own.
        if (value == null) return null;

        List<String> parts = List.of(value.split(":"));
        InetAddress address = InetAddress.getByName(parts.getFirst());

        // A public address could be a server with players on it.
        if (!address.isLoopbackAddress() && !address.isSiteLocalAddress()) throw new IllegalArgumentException("Only a server on this network can be tested.");

        return new InetSocketAddress(address, Integer.parseInt(parts.getLast()));
    }

    /**
     * @param seat A player's place in its room.
     * @return Its line.
     */

    LoadLine getLine(int seat) {
        return bad != null && seat == 1 ? bad : line;
    }
}
