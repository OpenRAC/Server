package com.openrac.server.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import com.openrac.net.MenuSchema;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.out.UiPacket;
import com.openrac.server.Session;
import com.openrac.server.party.Party;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The host's own program behind its pages (UI_HOOK). It is told by HTTP when a player's menus open
 * and when a player chooses a server action, and may answer with a line to show and with other
 * pages, for that player or for everyone in their room. A program that is slow, away or wrong
 * changes nothing.
 */

public final class UiHook {
    private static final int MOST_CALLS = 8; // Waiting per session. Past them a choice is dropped.
    private static final int MOST_BYTES = 65_536;
    private static final int MOST_NOTICE = 256; // Encoded bytes.
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private static final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static volatile URI address;

    private UiHook() {}

    /**
     * Sets where the host's program listens.
     * @param url An http or https address, empty for none. Anything else is logged and ignored.
     */

    public static void configure(String url) {
        address = null;
        if (url.isEmpty()) return;

        try {
            URI uri = URI.create(url);
            if (uri.getHost() == null || !List.of("http", "https").contains(uri.getScheme())) throw new IllegalArgumentException();
            address = uri;
            Log.info("UI hook on " + uri.getHost() + ".");
        } catch (IllegalArgumentException invalid) {
            Log.error("UI_HOOK is not an http or https address.");
        }
    }

    /**
     * Tells the program that a player's menus asked for their description.
     * @param session The player's session.
     */

    static void opened(Session session) {
        call(session, event(session, "open"));
    }

    /**
     * Tells the program what a player chose.
     * @param session The player's session.
     * @param key The action's key.
     * @param value The value chosen.
     * @param text What the player typed for it.
     * @return Whether there is a program.
     */

    static boolean chosen(Session session, String key, int value, String text) {
        JsonObject event = event(session, "action");
        event.addProperty("key", key);
        event.addProperty("value", value);
        event.addProperty("text", text);
        return call(session, event);
    }

    /** @return The parts every event has: who it is about and the room they are in. */

    private static JsonObject event(Session session, String name) {
        JsonObject event = new JsonObject();
        event.addProperty("event", name);
        event.addProperty("family", session.getUiFamily());
        event.addProperty("schema", session.getUiSchema());

        JsonObject player = new JsonObject();
        player.addProperty("session", session.getId());
        player.addProperty("name", session.getName());
        player.addProperty("account", session.getAccountId());
        event.add("player", player);

        Party party = session.getParty();
        if (party != null) event.addProperty("room", party.getCode());
        return event;
    }

    /** One call at a time per session, so the program's answers arrive in the order of the choices. */

    private static boolean call(Session session, JsonObject event) {
        URI target = address;
        if (target == null) return false;

        HttpRequest request = HttpRequest.newBuilder(target).timeout(TIMEOUT).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(event.toString())).build();
        if (!session.getUiCalls().add(() -> client.sendAsync(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MOST_BYTES))
                .thenAccept(response -> session.getChannel().eventLoop().execute(() -> answer(session, response)))))
            Log.warning("UI hook drop=busy session=" + session.getId());
        return true;
    }

    private static void answer(Session session, HttpResponse<byte[]> response) {
        // 204: nothing to say.
        if (response.statusCode() == 204) return;

        try {
            if (response.statusCode() != 200) throw new JsonParseException("status " + response.statusCode());

            JsonObject reply = MenuSchema.object(MenuSchema.parse(new String(response.body(), StandardCharsets.UTF_8)), "notice", "description", "room");
            String notice = MenuSchema.text(reply.get("notice"), MOST_NOTICE);
            boolean room = reply.has("room") && reply.get("room").getAsBoolean();
            UiController.Description description = reply.has("description")
                    ? UiController.describe(MenuSchema.object(reply.get("description"), "schema", "name", "revision", "limits", "text", "screens", "navigation", "show", "hide"), Map.of())
                    : null;
            Party party = session.getParty();

            // Only players whose menus asked for a description get one.
            for (Session each : room && party != null ? party.getMembers() : List.of(session)) {
                if (each.getUiFamily() == null) continue;
                if (description != null) description.send(each);
                if (!notice.isEmpty()) each.send(new UiPacket(Opcodes.Ui.NOTICE, notice));
            }
        } catch (IOException | RuntimeException invalid) {
            Log.warning("UI hook drop=invalid-reply session=" + session.getId() + " " + invalid.getMessage());
        }
    }

    /** The calls about one session. */

    public static final class Calls {
        private CompletableFuture<Void> last = CompletableFuture.completedFuture(null);
        private int waiting;

        private synchronized boolean add(java.util.function.Supplier<CompletableFuture<Void>> call) {
            if (waiting == MOST_CALLS) return false;

            waiting++;
            last = last.thenCompose(done -> call.get()).handle((done, failure) -> {
                if (failure != null) Log.warning("UI hook drop=no-reply " + failure.getMessage());
                finish();
                return null;
            });
            return true;
        }

        private synchronized void finish() {
            waiting--;
        }
    }
}
