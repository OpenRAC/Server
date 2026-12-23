package com.openrac.server.game.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.server.SocketClient;
import com.openrac.server.controllers.UiController;
import com.openrac.server.net.netty.GameChannelInitializer;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.net.SocketFactory;

/** Runs a host's own program behind its pages: what it is told, and what its answers do. */

@DisplayName("Ui Hook")
class UiHookTests {
    private static final String PAGE = """
            {"schema":3,"revision":%d,"screens":[{"id":"votes","title":"VOTES","items":[{"kind":"text","label":"%s"}]}]}
            """;

    private final EventLoopGroup group = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
    private final BlockingQueue<JsonObject> events = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> replies = new LinkedBlockingQueue<>(); // Empty: 204.
    private HttpServer program;
    private Channel server;
    private SocketClient client;

    @TempDir
    Path directory;

    @BeforeEach
    void start() throws Exception {
        UiController.load(directory);
        program = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        program.createContext("/ui", exchange -> {
            events.add(JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject());
            byte[] reply = Objects.requireNonNullElse(replies.poll(), "").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.length == 0 ? 204 : 200, reply.length == 0 ? -1 : reply.length);
            if (reply.length > 0) exchange.getResponseBody().write(reply);
            exchange.close();
        });
        program.start();
        UiHook.configure("http://127.0.0.1:" + program.getAddress().getPort() + "/ui");

        server = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(new GameChannelInitializer()).bind("127.0.0.1", 0).sync().channel();
        client = new SocketClient(((InetSocketAddress) server.localAddress()).getPort(), SocketFactory.getDefault());
        client.hello("Ratchet");
    }

    @AfterEach
    void stop() {
        UiHook.configure("");
        client.close();
        program.stop(0);
        server.close().syncUninterruptibly();
        group.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
    }

    private JsonObject event() throws InterruptedException {
        JsonObject event = events.poll(10, TimeUnit.SECONDS);
        Assertions.assertNotNull(event, "The program was told nothing.");
        return event;
    }

    private String description(int revision) {
        InputBuffer payload = client.receive(Packets.UI);
        Assertions.assertEquals(Opcodes.Ui.DESCRIPTION, Opcodes.Ui.get(payload.readUnsignedByte()));
        Assertions.assertEquals(revision, payload.readInt());
        return new String(payload.readRemainingBytes(), StandardCharsets.UTF_8);
    }

    private String notice() {
        InputBuffer payload = client.receive(Packets.UI);
        Assertions.assertEquals(Opcodes.Ui.NOTICE, Opcodes.Ui.get(payload.readUnsignedByte()));
        return payload.readString();
    }

    @Test
    @DisplayName("The program gives a player their pages and answers their choices")
    void testPages() throws InterruptedException {
        replies.add("{\"description\":" + PAGE.formatted(40, "Hello Ratchet") + "}");
        client.send(new UiPacket("rac3-60-1", (byte) 3));
        // The server's own comes first, whatever the program does.
        description(3);
        Assertions.assertTrue(description(40).contains("Hello Ratchet"));
        JsonObject opened = event();
        Assertions.assertEquals("open", opened.get("event").getAsString());
        Assertions.assertEquals("rac3-60-1", opened.get("family").getAsString());
        Assertions.assertEquals(3, opened.get("schema").getAsInt());
        Assertions.assertEquals("Ratchet", opened.getAsJsonObject("player").get("name").getAsString());

        replies.add("{\"notice\":\"Counted\",\"description\":" + PAGE.formatted(41, "One vote") + "}");
        client.send(new UiPacket("team", 2, "Fireflies"));
        Assertions.assertTrue(description(41).contains("One vote"));
        Assertions.assertEquals("Counted", notice());
        JsonObject action = event();
        Assertions.assertEquals("action", action.get("event").getAsString());
        Assertions.assertEquals("team", action.get("key").getAsString());
        Assertions.assertEquals(2, action.get("value").getAsInt());
        Assertions.assertEquals("Fireflies", action.get("text").getAsString());
    }

    @Test
    @DisplayName("A wrong answer changes nothing, and the next one still counts")
    void testWrongAnswers() throws InterruptedException {
        client.send(new UiPacket("rac3-60-1", (byte) 3));
        description(3);
        event();

        for (String wrong : new String[]{"not json", "{\"script\":\"x\"}", "{\"description\":{\"schema\":9}}"}) {
            replies.add(wrong);
            client.send(new UiPacket("vote", 1));
            event();
        }

        replies.add("{\"notice\":\"Still here\"}");
        client.send(new UiPacket("vote", 1));
        event();
        Assertions.assertEquals("Still here", notice());
    }
}
