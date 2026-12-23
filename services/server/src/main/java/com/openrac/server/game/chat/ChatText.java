package com.openrac.server.game.chat;

import com.openrac.server.system.constants.ChatConstants;
import com.openrac.server.utils.TextUtils;

/**
 * Tells text a player can read from text that would only look broken: control codes, or nothing
 * but spaces, fillers and detached marks, which could make a roster or a chat line unusable.
 */

public final class ChatText {
    /**
     * @param text A chat line as it was decoded.
     * @return Whether there is a visible base character and no control code.
     */

    public static boolean isDisplayable(String text) {
        return text.codePoints().noneMatch(TextUtils::isControl) && text.codePoints().anyMatch(ChatText::isBase);
    }

    /**
     * @param codePoint A code point.
     * @return Whether it draws something by itself: no space, filler or detached mark.
     */

    private static boolean isBase(int codePoint) {
        // Spaces only separate what is drawn.
        if (Character.isSpaceChar(codePoint)) return false;

        return switch (codePoint) {
            // These render as blanks though they are no spaces.
            case ChatConstants.HANGUL_CHOSEONG_FILLER, ChatConstants.HANGUL_JUNGSEONG_FILLER, ChatConstants.BRAILLE_BLANK,
                 ChatConstants.HANGUL_FILLER, ChatConstants.HALFWIDTH_HANGUL_FILLER -> false;

            default -> switch (Character.getType(codePoint)) {
                // Marks and unassigned code points draw nothing on their own.
                case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.UNASSIGNED -> false;
                default -> true;
            };
        };
    }
}
