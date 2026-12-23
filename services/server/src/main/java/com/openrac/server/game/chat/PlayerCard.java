package com.openrac.server.game.chat;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.values.CardState;
import com.openrac.common.utils.Utils;
import com.openrac.server.system.constants.ChatConstants;

/**
 * What a player says about its device and client, for other players and for a creator's rules.
 * Other clients only ever see the public part.
 * @param platform Windows, Linux, macOS, Android or other.
 * @param label Printable build target for other platforms.
 * @param input Active controller family, keyboard and mouse or touch.
 * @param version Client version.
 * @param build Revision.
 * @param official Whether the client says it is an official build.
 * @param mods Same declaration as admission.
 * @param visible Whether other players may see these fields.
 */

public record PlayerCard(int platform, String label, int input, String version, String build, boolean official, String mods, boolean visible) {
    /**
     * Reads a card. Its mods are only checked before it is published.
     * @param payload The entire CARD payload.
     * @return The card, or null when a field is invalid.
     */

    public static PlayerCard read(InputBuffer payload) {
        int platform = payload.readUnsignedByte();
        String label = payload.readStrictString(ChatConstants.MAX_CARD_LABEL);
        int input = payload.readUnsignedByte();
        String version = payload.readStrictString(ChatConstants.MAX_CARD_VERSION);
        String build = payload.readStrictString(ChatConstants.MAX_CARD_VERSION);
        int official = payload.readUnsignedByte();
        String mods = payload.readStrictString(ChatConstants.MAX_CARD_MODS);
        int visible = payload.readUnsignedByte();

        // Trailing bytes or out-of-range values reject the card.
        if (payload.size() != 0 || platform > ChatConstants.LAST_PLATFORM || input > ChatConstants.LAST_INPUT || official > 1 || visible > 1) return null;

        // Only other platforms name their own build target.
        if (platform == ChatConstants.LAST_PLATFORM ? !isReadable(label, ChatConstants.MAX_CARD_LABEL) : !label.isEmpty()) return null;

        // Version and build must be readable and present.
        if (!isReadable(version, ChatConstants.MAX_CARD_VERSION) || !isReadable(build, ChatConstants.MAX_CARD_VERSION)) return null;

        return new PlayerCard(platform, label, input, version, build, official == 1, mods, visible == 1);
    }

    /**
     * Writes the public part of a card.
     * @param buffer The buffer to append to.
     * @param card The card, or null when the player sent none.
     */

    public static void publish(OutputBuffer buffer, PlayerCard card) {
        // Readers tell a missing card from a hidden one.
        if (card == null) {
            buffer.writeUnsignedByte(CardState.ABSENT.ordinal());
            return;
        }

        buffer.writeUnsignedByte((card.visible ? CardState.VISIBLE : CardState.HIDDEN).ordinal());

        // Hidden cards share nothing past the state byte.
        if (!card.visible) return;

        buffer.writeUnsignedByte(card.platform);
        buffer.writeString(card.label);
        buffer.writeUnsignedByte(card.input);
        buffer.writeString(card.version);
        buffer.writeString(card.build);
        buffer.writeUnsignedByte(card.official ? 1 : 0);
        buffer.writeString(card.mods);
    }

    /**
     * @param text A field of the card.
     * @param limit The most characters it may have.
     * @return Whether it holds only printable ASCII, and more than spaces.
     */

    private static boolean isReadable(String text, int limit) {
        return Utils.isPrintable(text, limit) && !text.isBlank();
    }
}
