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
     * @return Whether there is a visible base character, no control code and no letter with more
     * than {@link ChatConstants#MAX_STACKED_MARKS} marks drawn over it.
     */

    public static boolean isDisplayable(String text) {
        return text.codePoints().noneMatch(TextUtils::isControl) && text.codePoints().anyMatch(ChatText::isBase) && !isStacked(text);
    }

    /**
     * @param text A chat line as it was decoded.
     * @return Whether marks pile up on one letter, which only draws over the lines around it.
     */

    private static boolean isStacked(String text) {
        int run = 0;

        for (int codePoint : text.codePoints().toArray()) {
            // Hidden code points leave the marks around them on one letter.
            if (isHidden(codePoint)) continue;

            run = isMark(codePoint) ? run + 1 : 0;

            if (run > ChatConstants.MAX_STACKED_MARKS) return true;
        }

        return false;
    }

    /**
     * @param codePoint A code point.
     * @return Whether it is drawn over the letter before it. Spacing marks, such as Burmese
     * vowels, take room of their own.
     */

    private static boolean isMark(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK -> true;
            default -> false;
        };
    }

    /**
     * @param codePoint A code point.
     * @return Whether it is unassigned but reserved for invisible use, so the game client skips it.
     */

    private static boolean isHidden(int codePoint) {
        if (Character.getType(codePoint) != Character.UNASSIGNED) return false;

        return codePoint == ChatConstants.RESERVED_INVISIBLE
                || codePoint >= ChatConstants.FIRST_RESERVED_SPECIAL && codePoint <= ChatConstants.LAST_RESERVED_SPECIAL
                || codePoint >= ChatConstants.FIRST_RESERVED_TAG && codePoint <= ChatConstants.LAST_RESERVED_TAG;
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
                // Marks draw nothing on their own.
                case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> false;

                // Code points newer than this Java, such as the latest emoji, still draw a box or
                // a question mark on the client, unless Unicode keeps them invisible.
                case Character.UNASSIGNED -> !isHidden(codePoint);
                default -> true;
            };
        };
    }
}
