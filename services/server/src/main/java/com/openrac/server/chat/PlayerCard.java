package com.openrac.server.chat;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;

/**
 * A self-report for display and host policy. Only the public projection goes to other clients.
 * @param platform Windows, Linux, macOS, Android or other.
 * @param label Printable build target for other platforms.
 * @param input Active controller family, keyboard and mouse or touch.
 * @param version Client version.
 * @param build Revision.
 * @param official Build provenance claimed by the client.
 * @param mods Same declaration as admission.
 * @param visible Whether other players may see these fields.
 */

public record PlayerCard(int platform, String label, int input, String version, String build, boolean official, String mods, boolean visible) {
    /**
     * @param in The entire CARD payload.
     * @return The report, or null for invalid fields.
     */

    public static PlayerCard read(InputBuffer in) {
        int platform = in.readUnsignedByte();
        String label = in.readStrictString(16);
        int input = in.readUnsignedByte();
        String version = in.readStrictString(32);
        String build = in.readStrictString(32);
        int official = in.readUnsignedByte();
        String mods = in.readStrictString(4);
        int visible = in.readUnsignedByte();

        if (in.size() != 0 || platform > 4 || input > 5 || official > 1 || visible > 1 || !mods.equals("none")) return null;
        if (!printable(label) || (platform == 4 ? label.isBlank() : !label.isEmpty())) return null;
        if (!printable(version) || version.isBlank() || !printable(build) || build.isBlank()) return null;

        return new PlayerCard(platform, label, input, version, build, official == 1, mods, visible == 1);
    }

    private static boolean printable(String value) {
        return value.chars().allMatch(c -> c >= 32 && c <= 126);
    }

    static void publish(OutputBuffer out, PlayerCard card) {
        out.writeUnsignedByte(card == null ? 0 : card.visible ? 2 : 1);
        if (card == null || !card.visible) return;

        out.writeUnsignedByte(card.platform);
        out.writeString(card.label);
        out.writeUnsignedByte(card.input);
        out.writeString(card.version);
        out.writeString(card.build);
        out.writeUnsignedByte(card.official ? 1 : 0);
        out.writeString(card.mods);
    }
}
