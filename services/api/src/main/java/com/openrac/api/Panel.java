package com.openrac.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.cookie.Cookie;
import io.netty.handler.codec.http.cookie.ServerCookieDecoder;

import com.openrac.identity.PlayerKeys;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** The browser uses path-scoped cookies. Native API callers still use explicit bearers. */

final class Panel {
    static final String PREFIX = "/admin/api/";
    private static final String SESSION = "__Secure-rac-session";
    private static final String CHECK = "__Secure-rac-check";
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; "
            + "img-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'; object-src 'none'; require-trusted-types-for 'script'";
    private static final Map<String, Asset> assets = Map.of(
            "/admin", load("index.html", "text/html"),
            "/admin/admin.js", load("admin.js", "text/javascript"),
            "/admin/admin.css", load("admin.css", "text/css"));

    final boolean interactive;
    private final String session;
    private final String check;
    private final List<String> supplied;
    private final boolean sameOrigin;

    Panel(HttpHeaders headers) {
        List<Cookie> cookies = headers.getAll(HttpHeaderNames.COOKIE).stream().flatMap(line -> ServerCookieDecoder.STRICT.decodeAll(line).stream()).toList();
        interactive = !headers.contains("X-OpenRAC-Background");
        session = read(cookies, SESSION);
        check = read(cookies, CHECK);
        supplied = headers.getAll("X-CSRF-Token");
        String site = headers.get("Sec-Fetch-Site", "same-origin");
        sameOrigin = site.equals("same-origin") || site.equals("none");
    }

    /** Refuse ambiguous credentials across cookie paths. */

    private static String read(List<Cookie> cookies, String key) {
        List<String> matches = cookies.stream().filter(c -> c.name().equals(key)).map(Cookie::value).toList();
        return matches.size() == 1 && matches.getFirst().matches("[A-Za-z0-9_-]{43}") ? matches.getFirst() : "";
    }

    /** @return An internal credential, never accepted on the public JSON routes. */

    String bearer() {
        return session.isEmpty() ? "" : "Bearer " + session;
    }

    /** Bind the browser nonce to the current login, including anonymous sign-in. */

    private static String csrf(String nonce, String token) {
        return PlayerKeys.hash("openrac-panel-v1/" + nonce + "/" + token);
    }

    /** @return Whether this same-origin request can perform the given operation. */

    boolean allows(String method) {
        return sameOrigin && (method.equals("GET") || !check.isEmpty() && supplied.size() == 1
                && Factors.equal(supplied.getFirst(), csrf(check, session)));
    }

    /** @return A fresh nonce on first use, stable across concurrent tabs. */

    Asset challenge() {
        String nonce = check.isEmpty() ? Factors.token() : check;
        return json(Router.json.toJson(Map.of("csrf", csrf(nonce, session), "signedIn", !session.isEmpty())), cookie(CHECK, nonce));
    }

    /** Exchange the API bearer for an HttpOnly cookie before serializing any response. */

    Asset response(String path, Router.Response result) {
        // A failed challenge should leave other signed-in tabs alone.
        if (result.status() != 200) return json(result.body(), null);
        if (path.equals("/v1/auth/logout")) return json(result.body(), cookie(SESSION, ""));
        JsonElement data = JsonParser.parseString(result.body());
        if (!path.equals("/v1/auth/totp") && !path.equals("/v1/auth/totp/setup")) {
            project(data);
            return json(Router.json.toJson(data), null);
        }

        JsonObject body = data.getAsJsonObject();
        String token = body.remove("token").getAsString();
        body.addProperty("csrf", csrf(check, token));
        return json(Router.json.toJson(body), cookie(SESSION, token));
    }

    /** Keep large account numbers exact when JavaScript reads a browser response. */

    private static void project(JsonElement element) {
        if (element.isJsonArray()) element.getAsJsonArray().forEach(Panel::project);
        if (!element.isJsonObject()) return;

        JsonObject object = element.getAsJsonObject();
        if (object.has("record") && object.has("digest")) {
            JsonElement record = object.remove("record");
            String text = record.isJsonPrimitive() ? ChatText.describe(record.getAsString()) : "Unreadable receipt";
            object.addProperty("description", text);
        }

        for (String key : object.keySet()) {
            JsonElement value = object.get(key);
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() && value.getAsLong() > 9_007_199_254_740_991L)
                object.addProperty(key, value.getAsString());
            else project(value);
        }
    }

    /** No persistent browser storage. The server enforces both session deadlines. */

    private static String cookie(String key, String value) {
        return key + "=" + value + "; Path=/admin; Secure; HttpOnly; SameSite=Strict" + (value.isEmpty() ? "; Max-Age=0" : "");
    }

    /** @return Only explicitly packaged resources, never filesystem paths. */

    static Asset asset(String uri) {
        return assets.get(uri.equals("/") || uri.equals("/admin/") ? "/admin" : uri);
    }

    /** Apply the same policy to the document, resources, errors and stream. */

    static void protect(HttpHeaders headers) {
        headers.set("Content-Security-Policy", CSP).set("X-Frame-Options", "DENY").set("Referrer-Policy", "no-referrer")
                .set("Cross-Origin-Resource-Policy", "same-origin").set("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
                .set("X-Content-Type-Options", "nosniff").set(HttpHeaderNames.CACHE_CONTROL, "no-store");
    }

    /** Load a fixed resource once from either a classes directory or the bundled jar. */

    private static Asset load(String file, String type) {
        try (InputStream stream = Panel.class.getResourceAsStream("/admin/" + file)) {
            return new Asset(type + "; charset=utf-8", stream.readAllBytes(), null);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot load admin resources.", failure);
        }
    }

    /** @return The UTF-8 JSON response with any cookie change. */

    static Asset json(String content, String cookie) {
        return new Asset("application/json; charset=utf-8", content.getBytes(java.nio.charset.StandardCharsets.UTF_8), cookie);
    }

    /** Fully encoded response to one request. */

    record Asset(String type, byte[] bytes, String cookie) {}
}
