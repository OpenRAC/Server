package com.openrac.api.utils;

/**
 * Text rules shared by query filters and body fields.
 */

public final class TextUtils {
    private TextUtils() {}

    /**
     * @param text Text from a request.
     * @param maxLength The most characters it may have.
     * @return Whether it fits and holds no control character or lone surrogate.
     */

    public static boolean isClean(String text, int maxLength) {
        return text.length() <= maxLength && text.codePoints().noneMatch(TextUtils::isForbidden);
    }

    /**
     * @param codePoint One character of a request.
     * @return Whether no field or filter may hold it.
     */

    private static boolean isForbidden(int codePoint) {
        return Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.SURROGATE;
    }
}
