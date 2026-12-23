package com.openrac.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.util.NetUtil;

import com.openrac.net.packets.model.IpPrefix;

import java.io.IOException;
import java.io.StringReader;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict, bounded request decoding shared by all resources. */

final class Input {
    final String method;
    final String path;
    final String[] parts;
    final JsonObject body;
    final Map<String, List<String>> filters;
    /** The reader asked for addresses with reveal=true. Without it they stay masked and nothing is audited. */
    final boolean addresses;
    final String ip;
    final String peer;
    final String authorization;
    final boolean mutation;
    final boolean header;
    String origin = "";
    String actor = "ANONYMOUS";
    String action;
    String target = "";
    String reason = "";
    boolean reveal;
    long retained;

    Input(String method, String uri, String ip, String authorization, boolean header, String content) {
        this.method = method;
        this.ip = ip;
        // Keep the original address for audit and the panel's second factor.
        byte[] bytes = NetUtil.createByteArrayFromIpAddressString(ip);
        peer = bytes == null ? ip : IpPrefix.network(bytes, bytes.length == 4 ? 32 : 64);
        this.authorization = authorization;
        this.header = header;
        mutation = !method.equals("GET");
        action = method;
        try {
            QueryStringDecoder request = new QueryStringDecoder(uri);
            path = request.rawPath();
            // Player names can contain spaces and escaped delimiters.
            boolean named = path.matches("/v1/web/(names|players|clans)/[^/]{1,128}");
            if (!named && !path.matches("/v1(/[A-Za-z0-9_-]{1,128}){1,7}") || uri.contains("#")) throw Problem.missing();

            parts = path.substring(4).split("/");
            if (named) parts[2] = QueryStringDecoder.decodeComponent(parts[2].replace("+", "%2B"));
            Map<String, List<String>> parameters = new java.util.LinkedHashMap<>(request.parameters());
            List<String> asked = parameters.remove("reveal");
            if (asked != null && !asked.equals(List.of("true"))) throw Problem.invalid();

            addresses = asked != null;
            filters = parameters;
            if (filters.size() > 12 || filters.values().stream().anyMatch(v -> v.size() != 1 || !clean(v.getFirst(), 128))) throw Problem.invalid();

            body = new JsonObject();
            if (!content.isEmpty()) parse(new JsonReader(new StringReader(content)), body, true);
        } catch (IOException | IllegalArgumentException | IllegalStateException malformed) {
            throw new Problem(400, "BAD_REQUEST", "Malformed JSON or URL.");
        }
    }

    /** Reject duplicates, trailing data, arbitrary nesting and implicit coercions. */

    private void parse(JsonReader in, JsonObject object, boolean top) throws IOException {
        in.setStrictness(Strictness.STRICT);
        in.beginObject();
        while (in.hasNext()) {
            String name = in.nextName();
            if (object.has(name) || !name.matches("[a-zA-Z]{1,32}")) throw Problem.invalid();

            switch (in.peek()) {
                case STRING -> object.addProperty(name, in.nextString());
                case BOOLEAN -> object.addProperty(name, in.nextBoolean());
                case NUMBER -> object.addProperty(name, Long.parseLong(in.nextString()));
                case BEGIN_ARRAY -> {
                    // Only scoped staff grants accept a flat string list.
                    if (!top || !name.equals("scopes") || !path.equals("/v1/admins")) throw Problem.invalid();

                    JsonArray scopes = new JsonArray();
                    in.beginArray();
                    while (in.hasNext()) {
                        // Limit both request work and future policy fanout.
                        if (scopes.size() >= 32 || in.peek() != JsonToken.STRING) throw Problem.invalid();

                        String scope = in.nextString();
                        if (!com.openrac.identity.PlayerKeys.valid(scope) || scopes.contains(new com.google.gson.JsonPrimitive(scope))) throw Problem.invalid();

                        scopes.add(scope);
                    }
                    in.endArray();
                    object.add(name, scopes);
                }
                case BEGIN_OBJECT -> {
                    if (!top || !name.equals("limits")) throw Problem.invalid();

                    JsonObject limits = new JsonObject();
                    parse(in, limits, false);
                    object.add(name, limits);
                }
                default -> throw Problem.invalid();
            }
        }
        in.endObject();
        if (top && in.peek() != JsonToken.END_DOCUMENT) throw Problem.invalid();
    }

    static boolean clean(String text, int max) {
        return text.length() <= max && text.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE);
    }

    void fields(String... allowed) {
        if (!Set.of(allowed).containsAll(body.keySet())) throw Problem.invalid();
    }

    void query(String... allowed) {
        Set<String> keys = Set.of(allowed);
        for (String key : filters.keySet())
            if (!key.equals("cursor") && !key.equals("limit") && !keys.contains(key)) throw Problem.invalid();
    }

    String text(String key, int max) {
        String value = optional(key, "", max);
        if (value.isBlank() || !value.equals(value.strip())) throw Problem.invalid();

        return value;
    }

    String optional(String key, String fallback, int max) {
        if (!body.has(key)) return fallback;

        JsonElement value = body.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !clean(value.getAsString(), max)) throw Problem.invalid();

        return value.getAsString();
    }

    boolean flag(String key, boolean fallback) {
        if (!body.has(key)) return fallback;

        JsonElement value = body.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw Problem.invalid();

        return value.getAsBoolean();
    }

    static int number(JsonObject object, String key, int fallback, int min, int max) {
        if (!object.has(key)) return fallback;

        JsonElement value = object.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || value.getAsLong() < min || value.getAsLong() > max) throw Problem.invalid();

        return value.getAsInt();
    }

    static long id(String value) {
        if (!value.matches("[1-9][0-9]{0,17}")) throw Problem.invalid();

        return Long.parseLong(value);
    }

    String get(String key) {
        return filters.getOrDefault(key, List.of("")).getFirst();
    }

    long time(String key, long fallback) {
        if (get(key).isEmpty()) return fallback;

        try {
            long millis = Instant.parse(get(key)).toEpochMilli();
            if (millis < 0) throw Problem.invalid();

            return millis;
        } catch (DateTimeParseException | ArithmeticException invalid) {
            throw Problem.invalid();
        }
    }

    int offset() {
        String cursor = get("cursor");
        if (cursor.isEmpty()) return 0;

        if (!cursor.matches("[0-9]{1,9}")) throw Problem.invalid();

        return Integer.parseInt(cursor);
    }

    int limit() {
        String requested = get("limit");
        if (requested.isEmpty()) return 50;

        if (!requested.matches("[1-9][0-9]?|100")) throw Problem.invalid();

        return Integer.parseInt(requested);
    }

    Object page(List<?> items) {
        int start = Math.min(offset(), items.size());
        return slice(items.subList(start, Math.min(start + limit() + 1, items.size())));
    }

    Object slice(List<?> items) {
        if (items.size() <= limit()) return Map.of("items", items);

        return Map.of("items", items.subList(0, limit()), "nextCursor", Integer.toString(offset() + limit()));
    }
}
