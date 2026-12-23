package com.openrac.fairplay;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * A bounded admin attachment. The region fills identities and durations. The game can
 * supply only the numeric sample stream and a plausibility mask. No free-form text.
 */
public record Evidence(int generation, int slot, int map, int mode, long reporter, int reporterSession,
                       int mask, long durationMs, String samples) {
    public static final int ROW = 20;
    public static final int MAX_ROWS = 61;
    public static final String CLAIM = "PLAYER_CLAIM";
    public static final String GAP = "SERVER_GAP";
    public static final String IDLE = "SELF_IDLE";
    private static final String[] reasons = {"SPEED", "DISPLACEMENT", "FIRE", "AMMO", "HEALTH", "DAMAGE"};

    /** @return The independent tests raised by one incident. */
    public static List<String> checks(int mask) {
        List<String> checks = new ArrayList<>();
        for (int i = 0; i < reasons.length; i++) if ((mask & (1 << i)) != 0) checks.add(reasons[i]);
        return checks;
    }

    /** Both the game ingress and the untrusted telemetry boundary check the same exact layout. */
    public static boolean valid(int mask, byte[] bytes) {
        if (mask <= 0 || mask >= 64 || bytes.length < ROW || bytes.length > MAX_ROWS * ROW || bytes.length % ROW != 0) return false;

        ByteBuffer data = ByteBuffer.wrap(bytes);
        int previous = 60001;
        for (int at = 0; at < bytes.length; at += ROW) {
            int age = Short.toUnsignedInt(data.getShort(at));
            int vehicle = Byte.toUnsignedInt(bytes[at + 11]);
            if (age >= previous || Byte.toUnsignedInt(bytes[at + 10]) > 15 || vehicle > 3 && vehicle != 255
                    || Byte.toUnsignedInt(bytes[at + 13]) >= 64 || Byte.toUnsignedInt(bytes[at + 19]) > 15) return false;
            previous = age;
        }
        return previous == 0 && bytes[bytes.length - 7] == mask;
    }

    /** A region must also attest to a coherent source, subject and event shape. */
    public boolean matches(String source, String reason, int session) {
        if (generation == 0 || slot < -1 || slot > 23 || map < 40 || map > 55 || mode < 0 || mode > 2
                || samples == null || samples.length() > 4 * ((MAX_ROWS * ROW + 2) / 3) || session < 1) return false;
        if (CLAIM.equals(source)) {
            try {
                return slot >= 0 && durationMs == 0 && reporter >= 0 && reporterSession > 0 && reporterSession != session
                        && valid(mask, Base64.getDecoder().decode(samples)) && reason.equals(checks(mask).getFirst());
            } catch (IllegalArgumentException malformed) {
                return false;
            }
        }
        if (mask != 0 || reporter != 0 || reporterSession != 0 || !samples.isEmpty()) return false;
        return GAP.equals(source) && slot == -1 && reason.equals("TRAFFIC_GAP") && durationMs >= 3000
                || IDLE.equals(source) && slot >= 0 && reason.equals("AFK") && durationMs >= 120000;
    }

    /** @return Chronological rows with coordinates in world units and health in hit points. */
    public List<Sample> decode() {
        List<Sample> result = new ArrayList<>();
        ByteBuffer data = ByteBuffer.wrap(Base64.getDecoder().decode(samples));
        while (data.hasRemaining()) {
            int age = data.getChar();
            double x = data.getChar() / 64d;
            double y = data.getChar() / 64d;
            double z = data.getChar() / 64d;
            short hp = data.getShort();
            result.add(new Sample(age, x, y, z, hp == Short.MIN_VALUE ? null : hp / 100d, data.get() & 255, data.get() & 255,
                    data.get() & 255, checks(data.get() & 255), data.getChar(), data.getChar(), data.get() & 255, data.get() & 255));
        }
        return result;
    }

    /** No packet bytes, input values or user-supplied strings reach the panel. */
    public record Sample(int ageMs, double x, double y, double z, Double health, int weapon, int vehicle, int context, List<String> checks,
                         int ammoMask, int intervalMs, int damage, int damageWeapon) {}
}
