package com.openrac.server.net;

/**
 * A moment in which a line takes longer than usual, as when somebody in the house starts a download.
 * @param extra Nanoseconds everything takes on top.
 * @param length Nanoseconds it lasts, zero for no such moment.
 */

record LoadHitch(long extra, long length) {
    private static final long MILLI = 1_000_000L;

    /**
     * Reads one from the command line.
     * @param value Milliseconds on top and milliseconds it lasts, such as {@code 150,1000}.
     * @return The hitch.
     */

    static LoadHitch parse(String value) {
        String[] parts = value.split(",");

        // Leaving one out would be read as something else.
        if (parts.length != 2) throw new IllegalArgumentException("A hitch is two numbers of ms, not " + value + ".");

        return new LoadHitch(Long.parseLong(parts[0]) * MILLI, Long.parseLong(parts[1]) * MILLI);
    }

    /**
     * @param age Nanoseconds since it began, negative before that.
     * @return What a datagram sent then takes on top.
     */

    long getExtra(long age) {
        return age >= 0 && age < length ? extra : 0;
    }
}
