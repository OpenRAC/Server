package com.openrac.results;

import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Opcodes.Participation;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One canonical RAC3 record. Only the game service supplies identities, host history and times.
 * The signature covers every byte from the domain separator through the last score.
 */
public record SignedResult(Match match, String signature) {
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] DOMAIN = "OpenRAC/SIGNED_RESULT\0".getBytes(StandardCharsets.US_ASCII);
    public static final String FAMILY = "rac3-60-1";
    public static final String GUEST = "0".repeat(64);

    /** One host election in the match timeline. */

    public record Host(int epoch, int client) {}

    /** The three mode-specific columns are unsigned bytes in both retail and wide messages. */
    public record Score(int kills, int deaths, int suicides, int first, int second, int third) {
        public static final Score ZERO = new Score(0, 0, 0, 0, 0, 0);

        /**
         * @param buffer Network-order score bytes.
         * @return One score in canonical field order.
         */

        public static Score read(ByteBuffer buffer) {
            return new Score(u16(buffer), u16(buffer), u16(buffer), u8(buffer), u8(buffer), u8(buffer));
        }

        /**
         * Writes one score in canonical field order.
         * @param buffer Destination buffer.
         */

        public void write(ByteBuffer buffer) {
            buffer.putShort((short) kills).putShort((short) deaths).putShort((short) suicides)
                    .put((byte) first).put((byte) second).put((byte) third);
        }

        /**
         * @param millis Time present in the match.
         * @return Whether these counters fit the time played.
         */

        public boolean plausible(long millis) {
            long limit = Math.min(32767, 10 + millis / 200);
            return kills >= 0 && kills <= limit && deaths >= 0 && deaths <= limit && suicides >= 0 && suicides <= deaths
                    && (first | second | third) >>> 8 == 0;
        }

        /**
         * @param prior Previously accepted score.
         * @return Whether the cumulative counters could follow the checkpoint.
         */

        public boolean follows(Score prior) {
            return kills >= prior.kills && deaths >= prior.deaths && suicides >= prior.suicides;
        }
    }

    /** The immutable starting identity of a local or guest seat. */

    public record Seat(int slot, int client, int local, int team, long account, String root) {
        /** @return The team or individual slot used to determine a winner. */

        public int side() {
            return team < 0 ? slot : team;
        }
    }

    /** Final participation and score of one starting seat. */

    public record Row(Seat seat, int played, Participation state, Score score) {}

    /** Reason zero is partial. In individual deathmatch the winning side is a game slot. */
    public record Match(UUID id, String issuer, int map, int mode, int rules, boolean individual, int limit, long start, long end,
                        List<Host> hosts, int reason, int blue, int red, int winner, List<Row> roster) {
        public Match {
            hosts = List.copyOf(hosts);
            roster = List.copyOf(roster);
        }

        /** @return Whether a corroborated final ended the match. */

        public boolean complete() {
            return reason != 0;
        }

        /** @return The canonical bytes covered by the issuer signature. */

        public byte[] body() {
            ByteBuffer out = ByteBuffer.allocate(Opcodes.RESULT_LIMIT - 64);
            out.put(DOMAIN).put((byte) Opcodes.RESULT_SCHEMA).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
            out.put(HEX.parseHex(issuer)).put(FAMILY.getBytes(StandardCharsets.US_ASCII));
            out.put((byte) map).put((byte) mode).putInt(rules).put((byte) (individual ? 1 : 0)).put((byte) limit).putLong(start).putLong(end);
            out.put((byte) hosts.size());
            for (Host host : hosts) out.putInt(host.epoch).put((byte) host.client);
            out.put((byte) reason).putShort((short) blue).putShort((short) red).put((byte) winner).put((byte) roster.size());
            for (Row row : roster) {
                Seat seat = row.seat;
                out.put((byte) seat.slot).put((byte) seat.client).put((byte) seat.local).put((byte) seat.team);
                out.putLong(seat.account).put(HEX.parseHex(seat.root)).putInt(row.played).put((byte) row.state.ordinal());
                row.score.write(out);
            }
            return Arrays.copyOf(out.array(), out.position());
        }

        /** Reject ambiguous bindings and impossible play before either ladder sees a match. */
        public boolean plausible(long now) {
            long duration = end - start;
            if (!PlayerKeys.valid(issuer) || issuer.equals(GUEST) || id.version() != 4 || id.variant() != 2
                    || map < 40 || map > 55 || mode < 0 || mode > 2 || individual && mode != 2 || limit < 0 || limit > 255
                    || start <= 0 || end <= start || end > now + 60_000 || duration > 21_600_000
                    || roster.size() < 2 || roster.size() > 24 || hosts.isEmpty() || hosts.size() > 24
                    || reason < 0 || reason > 5 || blue < 0 || red < 0 || blue > 65535 || red > 65535
                    || mode == 1 && (blue > 10 + duration / 1000 || red > 10 + duration / 1000)) return false;

            Set<Long> accounts = new HashSet<>();
            Set<String> roots = new HashSet<>();
            Set<Integer> clients = new HashSet<>();
            Set<Integer> sides = new HashSet<>();
            Row[] first = new Row[24];
            int last = -1;
            for (Row row : roster) {
                Seat seat = row.seat;
                if (seat.slot <= last || seat.slot >= 24 || seat.client < 0 || seat.client >= 24
                        || seat.local < 0 || seat.local > 1
                        || (individual ? seat.team != -1 : seat.team < 0 || seat.team >= (mode == 2 ? 8 : 2))
                        || row.played < 0 || row.played > duration || !row.score.plausible(row.played)
                        || seat.account < 0 || !PlayerKeys.valid(seat.root) || (seat.account == 0) != seat.root.equals(GUEST)) return false;
                if (seat.account != 0 && (seat.account > Integer.MAX_VALUE || seat.local != 0 || !accounts.add(seat.account) || !roots.add(seat.root))) return false;
                Row primary = first[seat.client];
                if (primary == null) {
                    if (seat.local != 0) return false;
                    first[seat.client] = row;
                } else {
                    if (seat.local != 1 || primary.seat.local != 0 || primary.played != row.played || primary.state != row.state) return false;
                    first[seat.client] = row;
                }
                clients.add(seat.client);
                if (row.state == Participation.PRESENT) sides.add(seat.side());
                last = seat.slot;
            }
            if (clients.size() < 2) return false;
            int epoch = hosts.getFirst().epoch;
            for (Host host : hosts)
                if (host.epoch < 0 || host.epoch != epoch++ || !clients.contains(host.client)) return false;
            if (!complete()) return winner == -1 && blue == 0 && red == 0;
            if (first[hosts.getLast().client()].state != Participation.PRESENT || winner != -1 && !sides.contains(winner)) return false;
            // func_L39_00670438 uses separate end conditions for the three game modes.
            if (reason == 2) {
                if (mode != 2 || limit == 0 || winner < 0) return false;
                int total = 0;
                for (Row row : roster) {
                    if (row.state == Participation.PRESENT && row.seat.side() == winner)
                        total += row.score.kills - row.score.suicides;
                }
                return total >= limit;
            }
            if (reason == 3) return mode == 0 && winner >= 0;
            if (reason == 4) return mode == 1 && limit > 0 && winner == (blue >= limit ? 0 : red >= limit ? 1 : -1) && winner >= 0;
            return winner == decide(mode, reason, blue, red, winner, roster);
        }
    }

    /** func_L39_00670D90 uses the objective winner for reasons 2 through 4. */
    public static int decide(int mode, int reason, int blue, int red, int objective, List<Row> rows) {
        if (reason == 0) return -1;
        if (reason != 1 && reason != 5) return objective;
        if (mode == 0) return -1;
        if (mode == 1) return blue == red ? -1 : blue > red ? 0 : 1;

        int[] points = new int[24], deaths = new int[24];
        Set<Integer> present = new HashSet<>();
        for (Row row : rows) {
            if (row.state != Participation.PRESENT) continue;
            int side = row.seat.side();
            present.add(side);
            points[side] += row.score.kills - row.score.suicides;
            deaths[side] += row.score.deaths;
        }
        int best = -1;
        boolean tied = false;
        for (int side : present) {
            if (best < 0 || points[side] > points[best] || points[side] == points[best] && deaths[side] < deaths[best]) {
                best = side;
                tied = false;
            } else if (points[side] == points[best] && deaths[side] == deaths[best]) tied = true;
        }
        return tied ? -1 : best;
    }

    /** @return The signed envelope for delivery and storage. */

    public byte[] bytes() {
        byte[] body = match.body();
        return ByteBuffer.allocate(body.length + 64).put(body).put(HEX.parseHex(signature)).array();
    }

    /** @return Whether the issuer signed this exact match body. */

    public boolean verified() {
        return PlayerKeys.verify(match.issuer, match.body(), signature);
    }

    /** Strict lengths and round-trip equality exclude alternate encodings and trailing data. */
    public static SignedResult read(byte[] bytes) {
        if (bytes.length > Opcodes.RESULT_LIMIT) throw new IllegalArgumentException("oversize");
        ByteBuffer in = ByteBuffer.wrap(bytes);
        try {
            in.get(new byte[DOMAIN.length + 1]);
            UUID id = new UUID(in.getLong(), in.getLong());
            String issuer = hex(in, 32);
            in.get(new byte[FAMILY.length()]);
            int map = u8(in), mode = u8(in), rules = in.getInt();
            boolean individual = u8(in) == 1;
            int limit = u8(in);
            long start = in.getLong(), end = in.getLong();
            List<Host> hosts = new ArrayList<>();
            for (int n = u8(in); n > 0; n--) hosts.add(new Host(in.getInt(), u8(in)));
            int reason = u8(in), blue = u16(in), red = u16(in), winner = in.get();
            List<Row> rows = new ArrayList<>();
            for (int n = u8(in); n > 0; n--) {
                Seat seat = new Seat(u8(in), u8(in), u8(in), in.get(), in.getLong(), hex(in, 32));
                int played = in.getInt(), state = u8(in);
                if (state >= Participation.values().length) throw new IllegalArgumentException("state");
                rows.add(new Row(seat, played, Participation.values()[state], Score.read(in)));
            }
            Match match = new Match(id, issuer, map, mode, rules, individual, limit, start, end, hosts, reason, blue, red, winner, rows);
            SignedResult result = new SignedResult(match, hex(in, 64));
            if (in.hasRemaining() || !Arrays.equals(bytes, result.bytes())) throw new IllegalArgumentException("noncanonical");
            return result;
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("truncated", e);
        }
    }

    private static String hex(ByteBuffer in, int size) {
        byte[] bytes = new byte[size];
        in.get(bytes);
        return HEX.formatHex(bytes);
    }

    private static int u8(ByteBuffer in) {
        return Byte.toUnsignedInt(in.get());
    }

    private static int u16(ByteBuffer in) {
        return Short.toUnsignedInt(in.getShort());
    }
}
