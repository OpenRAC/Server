package com.openrac.common.model.results;

import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.IdentityConstants;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.EnumUtils;
import com.openrac.common.utils.auth.PlayerKeys;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * One canonical record of a match. The signature covers every byte from the domain separator through
 * the last score.
 * @param match The match.
 * @param signature The issuer's Ed25519 signature in hex.
 */

public record SignedResult(Match match, String signature) {
    public static final String FAMILY = "rac3-60-1"; // The one game family with signed results.
    public static final String GUEST = "0".repeat(64); // The player key of a guest.

    private static final byte[] DOMAIN = "OpenRAC/SIGNED_RESULT\0".getBytes(StandardCharsets.US_ASCII);

    /**
     * Reads a signed envelope. Strict lengths and round-trip equality exclude alternate encodings and
     * trailing data.
     * @param bytes The envelope.
     * @return The result, whose signature is still to check.
     */

    public static SignedResult read(byte[] bytes) {
        // Nothing longer is ever stored.
        if (bytes.length > ResultConstants.RESULT_LIMIT) throw new IllegalArgumentException("oversize");

        ByteBuffer buffer = ByteBuffer.wrap(bytes);

        try {
            SignedResult result = new SignedResult(readMatch(buffer), readHex(buffer, ResultConstants.SIGNATURE_BYTES));

            // One match has exactly one encoding.
            if (buffer.hasRemaining() || !Arrays.equals(bytes, result.serialize())) throw new IllegalArgumentException("noncanonical");

            return result;
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated", exception);
        }
    }

    /**
     * @param buffer The envelope from its start.
     * @return The match before the signature.
     */

    private static Match readMatch(ByteBuffer buffer) {
        // The round trip checks the domain, the schema and the family.
        buffer.get(new byte[DOMAIN.length + 1]);

        UUID id = new UUID(buffer.getLong(), buffer.getLong());
        String issuer = readHex(buffer, IdentityConstants.KEY_BYTES);

        buffer.get(new byte[FAMILY.length()]);

        int map = readByte(buffer);
        int mode = readByte(buffer);
        int rules = buffer.getInt();
        boolean individual = readByte(buffer) == 1;
        int limit = readByte(buffer);
        long start = buffer.getLong();
        long end = buffer.getLong();
        List<HostElection> hosts = new ArrayList<>();

        for (int count = readByte(buffer); count > 0; count--) hosts.add(new HostElection(buffer.getInt(), readByte(buffer)));

        int reason = readByte(buffer);
        int blue = Short.toUnsignedInt(buffer.getShort());
        int red = Short.toUnsignedInt(buffer.getShort());
        int winner = buffer.get();
        List<RosterEntry> roster = new ArrayList<>();

        for (int count = readByte(buffer); count > 0; count--) roster.add(readPlayer(buffer));

        return new Match(id, issuer, map, mode, rules, individual, limit, start, end, hosts, reason, blue, red, winner, roster);
    }

    /**
     * @param buffer The envelope, at a player.
     * @return The player.
     */

    private static RosterEntry readPlayer(ByteBuffer buffer) {
        Seat seat = new Seat(readByte(buffer), readByte(buffer), readByte(buffer), buffer.get(), buffer.getLong(),
                readHex(buffer, IdentityConstants.KEY_BYTES));
        int played = buffer.getInt();
        Participation state = EnumUtils.get(Participation.values(), readByte(buffer));

        // A newer server may know another one.
        if (state == null) throw new IllegalArgumentException("state");

        return new RosterEntry(seat, played, state, Score.read(buffer));
    }

    /**
     * @param buffer The envelope.
     * @param size How many bytes to read.
     * @return They in hex.
     */

    private static String readHex(ByteBuffer buffer, int size) {
        byte[] bytes = new byte[size];

        buffer.get(bytes);

        return HexFormat.of().formatHex(bytes);
    }

    /**
     * @param buffer The envelope.
     * @return The next byte, unsigned.
     */

    private static int readByte(ByteBuffer buffer) {
        return Byte.toUnsignedInt(buffer.get());
    }

    /**
     * @param match A match.
     * @return The canonical bytes its issuer signs.
     */

    public static byte[] createBody(Match match) {
        ByteBuffer buffer = ByteBuffer.allocate(ResultConstants.RESULT_LIMIT - ResultConstants.SIGNATURE_BYTES);

        buffer.put(DOMAIN).put((byte) ResultConstants.RESULT_SCHEMA);
        buffer.putLong(match.id().getMostSignificantBits()).putLong(match.id().getLeastSignificantBits());
        buffer.put(HexFormat.of().parseHex(match.issuer())).put(FAMILY.getBytes(StandardCharsets.US_ASCII));
        buffer.put((byte) match.map()).put((byte) match.mode()).putInt(match.rules());
        buffer.put((byte) (match.individual() ? 1 : 0)).put((byte) match.limit()).putLong(match.start()).putLong(match.end());

        buffer.put((byte) match.hosts().size());

        for (HostElection host : match.hosts()) buffer.putInt(host.epoch()).put((byte) host.client());

        buffer.put((byte) match.reason()).putShort((short) match.blue()).putShort((short) match.red()).put((byte) match.winner());
        buffer.put((byte) match.roster().size());

        for (RosterEntry player : match.roster()) writePlayer(player, buffer);

        return Arrays.copyOf(buffer.array(), buffer.position());
    }

    /**
     * @param player A player.
     * @param buffer Where to write it.
     */

    private static void writePlayer(RosterEntry player, ByteBuffer buffer) {
        Seat seat = player.seat();

        buffer.put((byte) seat.slot()).put((byte) seat.client()).put((byte) seat.local()).put((byte) seat.team());
        buffer.putLong(seat.account()).put(HexFormat.of().parseHex(seat.root())).putInt(player.played()).put((byte) player.state().ordinal());
        player.score().write(buffer);
    }

    /**
     * @return Whether the issuer signed this exact match.
     */

    public boolean isVerified() {
        return PlayerKeys.verify(match.issuer(), createBody(match), signature);
    }

    /**
     * @return The signed envelope for delivery and storage.
     */

    public byte[] serialize() {
        byte[] body = createBody(match);

        return ByteBuffer.allocate(body.length + ResultConstants.SIGNATURE_BYTES).put(body).put(HexFormat.of().parseHex(signature)).array();
    }
}
