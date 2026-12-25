package com.openrac.common.model.fairplay;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.system.constants.EvidenceConstants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * What the staff see beside an automatic report. The region fills in identities and durations. The
 * game supplies only the samples and the checks they failed, never free text.
 * @param generation The running match of the room.
 * @param slot The player's slot in the game, or -1.
 * @param map The map, as the game numbers its levels.
 * @param mode The game mode.
 * @param reporter The account of the player whose game reported it, or 0.
 * @param reporterSession That player's session, or 0.
 * @param mask The failed checks, one bit each.
 * @param durationMs How long traffic stopped or the player idled, or 0.
 * @param samples The rows in Base64, or empty.
 */

public record Evidence(int generation, int slot, int map, int mode, long reporter, int reporterSession,
                       int mask, long durationMs, String samples) {
    private static final String[] checks = {"SPEED", "DISPLACEMENT", "FIRE", "AMMO", "HEALTH", "DAMAGE"};

    /**
     * The hub trusts a region to name a report's source and subject, not to invent its shape.
     * @param source Where the report comes from.
     * @param reason Why it was made.
     * @param session The reported player's session.
     * @return Whether this evidence belongs to such a report.
     */

    public boolean matches(String source, String reason, int session) {
        // No report starts without a match and a session.
        if (!isPlausible() || session < 1) return false;
        if (EvidenceConstants.CLAIM.equals(source)) return isClaim(reason, session);

        // The region's own observations carry a duration and nothing else.
        if (mask != 0 || reporter != 0 || reporterSession != 0 || !samples.isEmpty()) return false;

        return EvidenceConstants.GAP.equals(source) && slot == EvidenceConstants.NO_SLOT && reason.equals(EvidenceConstants.GAP_REASON)
                && durationMs >= EvidenceConstants.MIN_GAP_MS
                || EvidenceConstants.IDLE.equals(source) && slot >= 0 && reason.equals(EvidenceConstants.IDLE_REASON)
                && durationMs >= EvidenceConstants.MIN_IDLE_MS;
    }

    /**
     * @return Whether the match exists, and the samples are short enough to decode.
     */

    private boolean isPlausible() {
        return generation != 0 && slot >= EvidenceConstants.NO_SLOT && slot <= EvidenceConstants.LAST_SLOT
                && Arrays.stream(OnlineGame.values()).anyMatch(this::isFrom)
                && samples != null && samples.length() <= 4 * ((EvidenceConstants.MAX_ROWS * EvidenceConstants.ROW_BYTES + 2) / 3);
    }

    /**
     * @param reason Why the report was made.
     * @param session The reported player's session.
     * @return Whether another player's game can have reported it.
     */

    private boolean isClaim(String reason, int session) {
        try {
            return slot >= 0 && durationMs == 0 && reporter >= 0 && reporterSession > 0 && reporterSession != session
                    && hasValidSamples(Base64.getDecoder().decode(samples)) && reason.equals(getChecks(mask).getFirst());
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    /**
     * @return The samples from the oldest to the newest.
     */

    public List<Sample> decode() {
        List<Sample> decoded = new ArrayList<>();
        ByteBuffer data = ByteBuffer.wrap(Base64.getDecoder().decode(samples));

        while (data.hasRemaining()) decoded.add(Sample.read(data));

        return decoded;
    }

    /**
     * @param game A game.
     * @return Whether the evidence can be from one of its matches.
     */

    private boolean isFrom(OnlineGame game) {
        return game.isProgram(map) && game.isMode(mode);
    }

    /**
     * @param rows The raw samples.
     * @return Whether they keep the layout of a game that has the map and the mode.
     */

    private boolean hasValidSamples(byte[] rows) {
        return Arrays.stream(OnlineGame.values()).filter(this::isFrom).anyMatch(game -> isValid(game, mask, rows));
    }

    /**
     * The region checks a game's samples with this, and the hub a region's.
     * @param game The game.
     * @param mask The failed checks.
     * @param rows The raw samples.
     * @return Whether they keep the exact layout.
     */

    public static boolean isValid(OnlineGame game, int mask, byte[] rows) {
        // A frame is untrusted until its size and mask fit.
        if (mask <= 0 || mask > EvidenceConstants.MAX_MASK || rows.length < EvidenceConstants.ROW_BYTES
                || rows.length > EvidenceConstants.MAX_ROWS * EvidenceConstants.ROW_BYTES || rows.length % EvidenceConstants.ROW_BYTES != 0) return false;

        ByteBuffer data = ByteBuffer.wrap(rows);
        int previous = EvidenceConstants.MAX_AGE_MS + 1;

        for (int i = 0; i < rows.length; i += EvidenceConstants.ROW_BYTES) {
            int age = Short.toUnsignedInt(data.getShort(i));

            // Rows run from the oldest to the newest.
            if (age >= previous || !isValidRow(game, rows, i)) return false;

            previous = age;
        }

        // The last row is the incident itself.
        return previous == 0 && rows[rows.length - EvidenceConstants.ROW_BYTES + EvidenceConstants.MASK_OFFSET] == mask;
    }

    /**
     * @param game The game.
     * @param rows The raw samples.
     * @param start Where the row starts.
     * @return Whether its weapons, vehicle and checks exist.
     */

    private static boolean isValidRow(OnlineGame game, byte[] rows, int start) {
        boolean arsenal = game == OnlineGame.UP_YOUR_ARSENAL;
        // Deadlocked has more of both.
        int lastWeapon = arsenal ? EvidenceConstants.MAX_WEAPON : EvidenceConstants.DEADLOCKED_MAX_WEAPON;
        int lastVehicle = arsenal ? EvidenceConstants.MAX_VEHICLE : EvidenceConstants.DEADLOCKED_MAX_VEHICLE;
        int vehicle = Byte.toUnsignedInt(rows[start + EvidenceConstants.VEHICLE_OFFSET]);

        return Byte.toUnsignedInt(rows[start + EvidenceConstants.WEAPON_OFFSET]) <= lastWeapon
                && (vehicle <= lastVehicle || vehicle == EvidenceConstants.UNKNOWN_VEHICLE)
                && Byte.toUnsignedInt(rows[start + EvidenceConstants.MASK_OFFSET]) <= EvidenceConstants.MAX_MASK
                && Byte.toUnsignedInt(rows[start + EvidenceConstants.DAMAGE_WEAPON_OFFSET]) <= lastWeapon;
    }

    /**
     * @param mask Failed checks, one bit each.
     * @return Their names.
     */

    public static List<String> getChecks(int mask) {
        List<String> failed = new ArrayList<>();

        // Each check has its own bit.
        for (int i = 0; i < checks.length; i++)
            if ((mask & (1 << i)) != 0) failed.add(checks[i]);

        return failed;
    }

    /**
     * One moment of the reported player. No packet bytes, inputs or text from the game reach the staff.
     * @param ageMs How long before the incident.
     * @param x The position, in world units.
     * @param y The position, in world units.
     * @param z The position, in world units.
     * @param health The hit points, or null when unknown.
     * @param weapon The weapon in hand.
     * @param vehicle 0 on foot, 1 to 3 for a vehicle, or 255 when unknown.
     * @param context What else was going on, as the bits of docs/protocol.md.
     * @param checks The checks it failed.
     * @param ammoMask The weapons with ammunition left, as bits.
     * @param intervalMs The time between two shots, or 0 without any.
     * @param damage The damage dealt.
     * @param damageWeapon The weapon credited with it.
     */

    public record Sample(int ageMs, double x, double y, double z, Double health, int weapon, int vehicle, int context, List<String> checks,
                         int ammoMask, int intervalMs, int damage, int damageWeapon) {
        /**
         * @param data Verified rows, at the start of one.
         * @return The row.
         */

        private static Sample read(ByteBuffer data) {
            int age = data.getChar();
            double x = data.getChar() / EvidenceConstants.POSITION_UNITS;
            double y = data.getChar() / EvidenceConstants.POSITION_UNITS;
            double z = data.getChar() / EvidenceConstants.POSITION_UNITS;
            short health = data.getShort();

            return new Sample(age, x, y, z, health == Short.MIN_VALUE ? null : health / EvidenceConstants.HEALTH_UNITS, Byte.toUnsignedInt(data.get()),
                    Byte.toUnsignedInt(data.get()), Byte.toUnsignedInt(data.get()), getChecks(Byte.toUnsignedInt(data.get())), data.getChar(),
                    data.getChar(), Byte.toUnsignedInt(data.get()), Byte.toUnsignedInt(data.get()));
        }
    }
}
