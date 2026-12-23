package com.openrac.api;

import io.netty.handler.codec.http.DefaultHttpHeaders;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.OutgoingPacket;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Verify the payload the embedded report table receives. */
@DisplayName("Report panel")
class ReportPanelTests {
    @Test
    @DisplayName("Chat markup arrives as literal text and incomplete records retain their digest")
    void evidence() {
        String message = "<b>hello</b> & <img src=x>";
        OutgoingPacket frame = new OutgoingPacket(Packets.CHAT2.ordinal());
        frame.writeInt(2);
        frame.writeUnsignedByte(0);
        frame.writeUnsignedByte(0);
        frame.writeInt(3);
        frame.writeBytes(message.getBytes(StandardCharsets.UTF_8));
        String body = Base64.getEncoder().encodeToString(frame.toByteArray());
        List<Admin.Evidence> lines = List.of(new Admin.Evidence(1, 2, "first", body), new Admin.Evidence(2, 3, "second", "!"));
        String page = Router.json.toJson(Map.of("items", List.of(Map.of("evidence", lines))));
        Panel.Asset asset = new Panel(new DefaultHttpHeaders()).response("/v1/reports", new Router.Response(200, page));
        JsonObject row = JsonParser.parseString(new String(asset.bytes(), StandardCharsets.UTF_8)).getAsJsonObject()
                .getAsJsonArray("items").get(0).getAsJsonObject();
        JsonObject first = row.getAsJsonArray("evidence").get(0).getAsJsonObject();
        Assertions.assertEquals("City · Session 2 · " + message, first.get("description").getAsString());
        Assertions.assertFalse(first.has("record"));
        JsonObject second = row.getAsJsonArray("evidence").get(1).getAsJsonObject();
        Assertions.assertEquals("Unreadable receipt", second.get("description").getAsString());
        Assertions.assertEquals("second", second.get("digest").getAsString());
    }
}
