package com.openrac.api.net.http;

import com.openrac.api.system.constants.HttpConstants;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A route's path, such as /v1/rooms/{room}/members/{member}/kick. A parameter takes a type after a
 * colon: {flag:number}.
 */

final class PathTemplate {
    private final String text;
    private final List<Segment> segments;

    /**
     * @param text The path, with a name in braces per variable segment.
     */

    PathTemplate(String text) {
        this.text = text;
        segments = Arrays.stream(split(text)).map(PathTemplate::parse).toList();
    }

    /**
     * @param path A raw path.
     * @return Its segments, trailing empty ones included.
     */

    static String[] split(String path) {
        return path.split("/", -1);
    }

    /**
     * @param segment One segment of a template.
     * @return The literal or the parameter it stands for.
     */

    private static Segment parse(String segment) {
        // Anything outside braces matches itself.
        if (!segment.startsWith("{")) return new Segment(segment, null);

        String[] declaration = segment.substring(1, segment.length() - 1).split(":", 2);
        return new Segment(declaration[0], PathParameter.parse(declaration.length == 2 ? declaration[1] : ""));
    }

    /**
     * @param path The segments of a raw path.
     * @return Its decoded parameters in order, or null when it is another path.
     */

    Map<String, String> match(String[] path) {
        // Every segment counts, so a longer path is another route.
        if (path.length != segments.size()) return null;

        Map<String, String> parameters = new LinkedHashMap<>();
        for (int i = 0; i < path.length; i++) {
            Segment segment = segments.get(i);
            // One wrong segment rules the route out.
            if (!segment.matches(path[i])) return null;

            // Literals carry no value.
            if (segment.type != null) parameters.put(segment.name, segment.type.decode(path[i]));
        }
        return parameters;
    }

    /**
     * @param path The segments of a raw path.
     * @return Whether it names the same website collection, such as players in /v1/web/players.
     */

    boolean sharesCollection(String[] path) {
        int index = HttpConstants.WEBSITE_COLLECTION;
        return path.length > index && segments.size() > index && segments.get(index).matches(path[index]);
    }

    /**
     * @return Whether a segment takes text the general path rule refuses.
     */

    boolean isFreeForm() {
        return segments.stream().anyMatch(segment -> segment.type == PathParameter.NAME);
    }

    /**
     * @return The path with a bare {} per parameter, equal for two templates that would collide.
     */

    String getShape() {
        return text.replaceAll("\\{[^}]*}", "{}");
    }

    /**
     * One segment of the path.
     * @param name The literal text or the parameter's name.
     * @param type The parameter's type, null for a literal.
     */

    private record Segment(String name, PathParameter type) {

        /**
         * @param segment A raw path segment.
         * @return Whether this segment accepts it.
         */

        boolean matches(String segment) {
            return type == null ? name.equals(segment) : type.matches(segment);
        }
    }
}
