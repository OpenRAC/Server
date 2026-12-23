package com.openrac.api.net.http;

import io.netty.handler.codec.http.QueryStringDecoder;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a variable path segment may hold. A segment that does not fit is an unknown path.
 */

public enum PathParameter {
    TEXT("[A-Za-z0-9_-]{1,128}"),
    NUMBER("[1-9][0-9]{0,17}"),
    REPORT("[a-f0-9-]{36}"),
    NAME("[^/]{1,128}"); // Player names hold spaces and escaped delimiters.

    private final Pattern pattern;

    /**
     * @param pattern What the raw segment must match.
     */

    PathParameter(String pattern) {
        this.pattern = Pattern.compile(pattern);
    }

    /**
     * @param type The type in a path template, empty for plain text.
     * @return Its parameter type.
     */

    static PathParameter parse(String type) {
        return type.isEmpty() ? TEXT : valueOf(type.toUpperCase(Locale.ROOT));
    }

    /**
     * @param segment A raw path segment.
     * @return Whether it fits this type.
     */

    boolean matches(String segment) {
        return pattern.matcher(segment).matches();
    }

    /**
     * @param segment A raw segment that matched.
     * @return The value, unescaped for names. A plus sign stays a plus sign.
     */

    String decode(String segment) {
        return this == NAME ? QueryStringDecoder.decodeComponent(segment.replace("+", "%2B")) : segment;
    }
}
