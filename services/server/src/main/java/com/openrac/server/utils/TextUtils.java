package com.openrac.server.utils;

import com.openrac.server.system.constants.ModerationConstants;

import java.net.URI;

/**
 * Bounds text before it goes out: lengths in encoded bytes, addresses only when they are safe to open.
 */

public final class TextUtils {
    private TextUtils() {}

    /**
     * Cuts a text at a whole character.
     * @param text The text.
     * @param limit The most UTF-8 bytes it may take.
     * @return As much of its start as fits.
     */

    public static String clip(String text, int limit) {
        int end = 0;
        int bytes = 0;

        while (end < text.length()) {
            int character = text.codePointAt(end);

            // UTF-8 takes one to four bytes per character.
            bytes += character < 0x80 ? 1 : character < 0x800 ? 2 : character < 0x10000 ? 3 : 4;

            // Half a character would show as a question mark.
            if (bytes > limit) break;

            end += Character.charCount(character);
        }

        return text.substring(0, end);
    }

    /**
     * Checks an address a client may be sent to.
     * @param text The address.
     * @return It in ASCII, or an empty text for anything but a short https address without credentials.
     */

    public static String toSecureUrl(String text) {
        try {
            URI uri = URI.create(text);

            // A login in the address would disguise where it leads.
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null) return "";

            String address = uri.toASCIIString();

            // The wire field takes no longer one.
            return address.length() <= ModerationConstants.MAX_URL_BYTES ? address : "";
        } catch (IllegalArgumentException ignored) {
            // A bad optional URL must never hide a sanction.
            return "";
        }
    }

    /**
     * @param codePoint A code point.
     * @return Whether it could break a line or hide in it: a control, format or separator code.
     */

    public static boolean isControl(int codePoint) {
        // Tabs and line breaks among them.
        if (Character.isISOControl(codePoint)) return true;

        return switch (Character.getType(codePoint)) {
            case Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true;
            default -> false;
        };
    }
}
