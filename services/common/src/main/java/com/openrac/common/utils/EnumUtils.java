package com.openrac.common.utils;

/**
 * Reads the enums whose ordinals are wire bytes.
 */

public final class EnumUtils {

    private EnumUtils() {}

    /**
     * Resolves an enum constant from the byte that stands for it.
     * @param values The enum's values, in wire order.
     * @param ordinal The byte read from the wire.
     * @param <E> The enum.
     * @return The matching constant, or null if the byte is out of range.
     */

    public static <E extends Enum<E>> E get(E[] values, int ordinal) {
        // Past either end is a value this release does not know.
        if (ordinal < 0 || ordinal >= values.length) return null;

        return values[ordinal];
    }
}
