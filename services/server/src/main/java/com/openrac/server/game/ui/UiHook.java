package com.openrac.server.game.ui;

import com.google.gson.JsonObject;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.UiConstants;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The host's own program behind its pages (UI_HOOK). It is told by HTTP when a player's menus open
 * and when a player chooses a server action, and may answer with a line to show and with other
 * pages, for that player or for everyone in their room. A program that is slow, away or wrong
 * changes nothing.
 */

public final class UiHook {
    private static final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(UiConstants.HOOK_CONNECT_SECONDS)).build();

    private static volatile URI address; // Null while there is no program.

    private UiHook() {}

    /**
     * Sets where the host's program listens.
     * @param url An http or https address, empty for none. Anything else is logged and ignored.
     */

    public static void configure(String url) {
        address = null;

        // Most hosts run no program of their own.
        if (url.isEmpty()) return;

        try {
            URI uri = URI.create(url);

            // A path alone has no host to call.
            if (uri.getHost() == null || !List.of("http", "https").contains(uri.getScheme())) throw new IllegalArgumentException();

            address = uri;
            Log.info("UI hook on " + uri.getHost() + ".");
        } catch (IllegalArgumentException exception) {
            Log.error("UI_HOOK is not an http or https address.");
        }
    }

    /**
     * Tells the program that a player's menus asked for their description.
     * @param session The player's session.
     */

    public static void notifyOpened(Session session) {
        call(session, createEvent(session, "open"));
    }

    /**
     * Tells the program what a player chose.
     * @param session The player's session.
     * @param key The action's key.
     * @param value The value chosen.
     * @param text What the player typed for it.
     * @return Whether there is a program.
     */

    public static boolean notifyChosen(Session session, String key, int value, String text) {
        JsonObject event = createEvent(session, "action");

        event.addProperty("key", key);
        event.addProperty("value", value);
        event.addProperty("text", text);

        return call(session, event);
    }

    /**
     * Starts an event with what every one has: who it is about and the room they are in.
     * @param session The player's session.
     * @param name What happened.
     * @return The event.
     */

    private static JsonObject createEvent(Session session, String name) {
        JsonObject event = new JsonObject();
        JsonObject player = new JsonObject();
        Party party = session.getParty();

        event.addProperty("event", name);
        event.addProperty("family", session.getUi().getFamily());
        event.addProperty("schema", session.getUi().getSchema());

        player.addProperty("session", session.getId());
        player.addProperty("name", session.getName());
        player.addProperty("account", session.getAccountId());
        event.add("player", player);

        // The menus also open outside of a room.
        if (party != null) event.addProperty("room", party.getCode());

        return event;
    }

    /**
     * Sends an event to the program.
     * @param session The player's session.
     * @param event The event.
     * @return Whether there is a program.
     */

    private static boolean call(Session session, JsonObject event) {
        URI target = address;

        // Most hosts run no program of their own.
        if (target == null) return false;

        HttpRequest request = HttpRequest.newBuilder(target)
                .timeout(Duration.ofSeconds(UiConstants.HOOK_TIMEOUT_SECONDS))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(event.toString()))
                .build();

        // The program may be slower than the player.
        if (!session.getUi().getCalls().add(() -> send(session, request))) Log.warning("UI hook drop=busy session=" + session.getId());

        return true;
    }

    /**
     * Calls the program, and takes its answer on the player's own event loop.
     * @param session The player's session.
     * @param request The request.
     * @return Done once it answered.
     */

    private static CompletableFuture<Void> send(Session session, HttpRequest request) {
        HttpResponse.BodyHandler<byte[]> limited = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), UiConstants.MAX_HOOK_REPLY_BYTES);

        return client.sendAsync(request, limited)
                .thenAccept(response -> session.getChannel().eventLoop().execute(() -> handleResponse(session, response)));
    }

    /**
     * Shows what the program answered.
     * @param session The player's session.
     * @param response The program's response.
     */

    private static void handleResponse(Session session, HttpResponse<byte[]> response) {
        // The program had nothing to say.
        if (response.statusCode() == HttpURLConnection.HTTP_NO_CONTENT) return;

        try {
            HookReply reply = HookReply.read(response);
            Party party = session.getParty();

            // The player may have left the room meanwhile.
            List<Session> audience = reply.room() && party != null ? party.getMembers() : List.of(session);

            for (Session member : audience) reply.send(member);
        } catch (IOException | RuntimeException exception) {
            Log.warning("UI hook drop=invalid-reply session=" + session.getId() + " " + exception.getMessage());
        }
    }
}
