package com.openrac.server.game.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.net.schema.JsonFields;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.UiConstants;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * What the host's program wants shown after a call.
 * @param notice A line to show, empty for none.
 * @param description Other pages, or null for none.
 * @param room Whether everybody in the player's room gets them.
 */

record HookReply(String notice, UiDescription description, boolean room) {
    /**
     * Reads an answer. A field nobody knows makes it invalid.
     * @param response The program's response.
     * @return The reply.
     * @throws IOException If the body is no JSON of a sane depth.
     */

    static HookReply read(HttpResponse<byte[]> response) throws IOException {
        // A host's program answers 200, or nothing counts.
        if (response.statusCode() != HttpURLConnection.HTTP_OK) throw new JsonParseException("status " + response.statusCode());

        JsonObject reply = JsonFields.readObject(JsonFields.parse(new String(response.body(), StandardCharsets.UTF_8)), "notice", "description", "room");
        String notice = JsonFields.readText(reply.get("notice"), UiConstants.MAX_HOOK_NOTICE_BYTES);
        boolean room = reply.has("room") && reply.get("room").getAsBoolean();

        return new HookReply(notice, reply.has("description") ? readDescription(reply) : null, room);
    }

    /**
     * Reads the pages, which take no notices of their own: the program answers their actions.
     * @param reply The answer.
     * @return The description.
     */

    private static UiDescription readDescription(JsonObject reply) {
        JsonObject client = JsonFields.readObject(reply.get("description"), "schema", "name", "revision", "limits", "text", "screens", "navigation", "show", "hide");

        return UiDescription.create(client, Map.of());
    }

    /**
     * Shows the reply to one player.
     * @param session The player.
     */

    void send(Session session) {
        // Only players whose menus asked for a description get one.
        if (session.getUi().getFamily() == null) return;

        // The program may answer with new pages.
        if (description != null) session.send(description.createPacket(session.getUi().getSchema()));
        // It may answer with a line to show.
        if (!notice.isEmpty()) session.send(new UiPacket(Opcodes.Ui.NOTICE, notice));
    }
}
