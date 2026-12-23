package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonParseException;
import com.openrac.net.MenuSchema;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.UiPacket;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.ui.UiController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the UI descriptions on the real pipeline: the built-in one of a game, a host's file for a
 * family or a game, the server block that stays on the server, and the notices answering actions.
 */

@DisplayName("Ui Flow")
public class UiFlowTests {
    private static final String PAGES = """
            {"schema":3,"name":"Veldin","revision":12,"text":{"motd":"Hello"},"show":"night","hide":["clan"],
             "screens":[{"id":"night","title":"SIEGE NIGHT","help":"Tonight.","on":["online","staging"],"items":[
               {"kind":"text","label":"Starts at eight","look":"heading","align":"centre","colour":"#7AE68C"},
               {"kind":"choice","key":"map","label":"MAP","choices":["A","B"],"value":1,"action":"server:vote","help":"One."},
               {"kind":"toggle","key":"call","label":"CALL ME","value":1,"action":"server:call"},
               {"kind":"number","key":"bolts","label":"BOLTS","low":-5,"high":5,"step":5,"value":5,"action":"server:bet"},
               {"kind":"input","key":"team","label":"TEAM","text":"x","most":12,"action":"server:team"},
               {"kind":"table","columns":[{"label":"WHO","width":70},{"width":30,"align":"right"}],
                "rows":[["Nick","1"]],"action":"server:who"},
               {"kind":"button","label":"FIND","action":"game:find"},
               {"kind":"button","label":"RULES","action":"open:rules"}]},
              {"id":"rules","title":"RULES","items":[{"kind":"text","label":""},{"kind":"button","label":"OK","action":"back"}]}],
             "server":{"notices":{"vote":"Thanks"}}}
            """;

    private final List<Client> clients = new ArrayList<>();

    @TempDir
    Path directory;

    /**
     * Starts each test with no host files.
     */

    @BeforeEach
    public void clearDescriptions() {
        UiController.load(directory);
    }

    /**
     * Disconnects every client.
     */

    @AfterEach
    public void closeClients() {
        for (Client client : clients) client.channel.close();
    }

    /**
     * Connects a player and says hello.
     * @param name The display name.
     * @return The greeted client.
     */

    private Client connect(String name) {
        Client client = new Client();

        clients.add(client);
        client.hello(name);

        return client;
    }

    /**
     * Asks for a family's description and reads the answer.
     * @param client The asking client.
     * @param family The game family.
     * @return The description's payload after the opcode: revision, then JSON.
     */

    private static InputBuffer get(Client client, String family) {
        client.send(new UiPacket(Opcodes.Ui.GET, family));

        InputBuffer payload = client.receive(Packets.UI);

        Assertions.assertEquals(Opcodes.Ui.DESCRIPTION, Opcodes.Ui.get(payload.readUnsignedByte()));

        return payload;
    }

    /**
     * Writes a host's description file and reloads the directory.
     * @param stem The family or game it is for.
     * @param json The file's contents.
     * @throws IOException If the file cannot be written.
     */

    private void write(String stem, String json) throws IOException {
        Files.writeString(directory.resolve(stem + ".json"), json, StandardCharsets.UTF_8);
        UiController.load(directory);
    }

    @Nested
    @DisplayName("Wire Tests")
    class WireTests {

        @Test
        @DisplayName("Negotiated notices retain the callback and older clients get whole characters")
        void testNoticeDelivery() {
            Client client = connect("Player");
            Session session = SessionRegistry.get(client.id);
            Admin.Notice notice = new Admin.Notice(Admin.NoticeKind.WARNING, "é".repeat(256), "server:rules");
            RegionAdmin.deliver(session, notice);
            for (int i = 0; i < 2; i++) {
                InputBuffer text = client.receive(Packets.UI);
                Assertions.assertEquals(Opcodes.Ui.NOTICE.ordinal(), text.readUnsignedByte());
                Assertions.assertEquals("é".repeat(128), text.readString());
                Assertions.assertEquals(0, text.size());
            }
            session.setExtensions(NetworkConstants.EXT_NOTICES);
            RegionAdmin.deliver(session, notice);
            InputBuffer extended = client.receive(Packets.UI);
            Assertions.assertEquals(Opcodes.Ui.NOTICE.ordinal(), extended.readUnsignedByte());
            Assertions.assertEquals(notice.text(), extended.readString());
            Assertions.assertEquals(notice.kind().ordinal(), extended.readUnsignedByte());
            Assertions.assertEquals(notice.action(), extended.readString());
            Assertions.assertEquals(0, extended.size());
        }

        @Test
        @DisplayName("The server says it answers UI requests")
        public void testFeatureBit() {
            Assertions.assertEquals(NetworkConstants.FEATURE_UI, connect("Ratchet").features & NetworkConstants.FEATURE_UI);
        }

        @Test
        @DisplayName("An unknown UI opcode closes the connection")
        public void testServerOpcodeRejected() {
            Client client = connect("Ratchet");

            client.send(new UiPacket(Opcodes.Ui.NOTICE, "x"));

            Assertions.assertFalse(client.channel.isActive());
        }

        @Test
        @DisplayName("Typed text over the limit or with control characters closes the connection")
        void testTypedText() {
            for (String text : List.of("x".repeat(201), "a\nb")) {
                Client client = connect("Ratchet");
                client.send(new UiPacket("team", 0, text));
                Assertions.assertFalse(client.channel.isActive());
            }
        }
    }

    @Nested
    @DisplayName("Description Tests")
    class DescriptionTests {

        @Test
        @DisplayName("Menu publications omit invalid files and private dictionaries")
        void testMenuPublication() throws IOException {
            write("rac3", "invalid");
            write("rac3-pal-1", """
                    {"schema":1,"revision":17,"server":{"notices":{"hint":"Private"}}}
                    """);
            List<Admin.Menu> menus = UiController.menus().items();
            Assertions.assertEquals(3, menus.size());
            Assertions.assertEquals("BUILTIN", menus.getFirst().source());
            Assertions.assertEquals("INVALID", menus.get(1).validation());
            Assertions.assertTrue(menus.get(1).json().isEmpty());
            Assertions.assertEquals(17, menus.getLast().revision());
            Assertions.assertFalse(menus.toString().contains("Private"));
        }

        @Test
        @DisplayName("Up Your Arsenal gets its built-in description of the game's own menus")
        public void testBuiltIn() {
            InputBuffer payload = get(connect("Ratchet"), "rac3-pal-1");

            Assertions.assertEquals(3, payload.readInt());

            String json = new String(payload.readRemainingBytes(), StandardCharsets.UTF_8);

            Assertions.assertTrue(json.contains("\"game_list\""));
            Assertions.assertTrue(json.contains("Welcome to OpenRAC multiplayer servers!"));
            Assertions.assertTrue(json.contains("PAL and NTSC players can now play together in one lobby!"));
        }

        @Test
        @DisplayName("A game without a description gets none")
        public void testNone() {
            InputBuffer payload = get(connect("Ratchet"), "rac1-60-1");

            Assertions.assertEquals(0, payload.readInt());
            Assertions.assertEquals(0, payload.readRemainingBytes().length);
        }

        @Test
        @DisplayName("A family's file wins over its game's, which wins over the built-in one")
        public void testFallbacks() throws IOException {
            write("rac3", "{\"schema\": 1, \"revision\": 5}");
            write("rac3-pal-1", "{\"schema\": 1, \"revision\": 7}");

            Assertions.assertEquals(7, get(connect("Ratchet"), "rac3-pal-1").readInt());
            Assertions.assertEquals(5, get(connect("Clank"), "rac3-ntsc-1").readInt());
        }

        @Test
        @DisplayName("Invalid files are skipped and the next description serves")
        public void testInvalidSkipped() throws IOException {
            write("rac3", "{\"schema\": 2, \"revision\": 5}");
            write("rac3-pal-1", "[1, 2]");

            Assertions.assertEquals(3, get(connect("Ratchet"), "rac3-pal-1").readInt());
        }

        @Test
        @DisplayName("Version 2 orders local controls without exposing notice configuration")
        void testNativeControls() throws IOException {
            write("rac3", """
                    {"schema":2,"revision":27,"navigation":{
                      "online_play":[{"kind":"button","key":"find"}],
                      "create_game":[{"kind":"edit","key":"name"},{"kind":"choice","key":"map"}],
                      "city_select":[{"kind":"list","key":"cities"}],
                      "lobby":[{"kind":"edit","key":"chat"}],
                      "staging":[{"kind":"list","key":"players"}],
                      "player":[{"kind":"button","key":"actions"}],
                      "picker":[{"kind":"choice","key":"skin"}],
                      "chat":[{"kind":"button","key":"done"}]},
                      "server":{"notices":{"vote":"Recorded"}}}
                    """);
            InputBuffer payload = get(connect("Ratchet"), "rac3-60-1");
            Assertions.assertEquals(27, payload.readInt());
            String json = new String(payload.readRemainingBytes(), StandardCharsets.UTF_8);
            Assertions.assertTrue(json.contains("\"navigation\""));
            Assertions.assertFalse(json.contains("Recorded"));
        }

        @Test
        @DisplayName("A malformed family file cannot mask a valid game description")
        void testMalformedControls() throws IOException {
            write("rac3", """
                    {"schema":1,"revision":18,"screens":[{"id":"game_list",
                      "columns":[{"field":"name","width":100}],
                      "items":[{"kind":"table","key":"games","action":"game:join"},
                               {"kind":"button","label":"Rules","action":"open:rules"}]},
                      {"id":"rules","items":[{"kind":"choice","key":"vote","label":"Vote",
                        "choices":["A","B"],"action":"server:vote"}]}]}
                    """);
            for (String invalid : List.of(
                    "\"schema\":1,\"schema\":1",
                    "\"schema\":1.5",
                    "\"schema\":1,\"revision\":1e30",
                    "\"schema\":1,\"server\":{\"notices\":[]}",
                    "\"schema\":1,\"name\":\"ééééééééééééééééééééé\"",
                    "\"schema\":1,\"screens\":[{\"id\":\"x\",\"items\":[{\"kind\":\"button\",\"label\":\"X\",\"action\":\"game:kick\"}]}]",
                    "\"schema\":1,\"navigation\":{}",
                    "\"schema\":2,\"navigation\":{\"unknown\":[]}",
                    "\"schema\":2,\"navigation\":{\"lobby\":[{\"kind\":\"list\",\"key\":\"chat\"}]}",
                    "\"schema\":2,\"navigation\":{\"lobby\":[{\"kind\":\"edit\",\"key\":\"chat\",\"action\":\"server:ban\"}]}",
                    "\"schema\":2,\"navigation\":{\"lobby\":[{\"kind\":\"edit\",\"key\":\"chat\"},{\"kind\":\"edit\",\"key\":\"chat\"}]}")) {
                write("rac3-60-1", "{" + invalid + "}");
                Client client = connect("Guest" + clients.size());
                Assertions.assertEquals(18, get(client, "rac3-60-1").readInt(), invalid);
                client.channel.close();
            }
        }

        @Test
        @DisplayName("Pages of the server's own reach the clients that read them, the others get its texts")
        void testPages() throws IOException {
            write("rac3", PAGES);
            Client client = connect("Ratchet");
            client.send(new UiPacket("rac3-60-1", (byte) 3));
            InputBuffer payload = client.receive(Packets.UI);
            Assertions.assertEquals(Opcodes.Ui.DESCRIPTION, Opcodes.Ui.get(payload.readUnsignedByte()));
            Assertions.assertEquals(12, payload.readInt());
            String json = new String(payload.readRemainingBytes(), StandardCharsets.UTF_8);
            Assertions.assertTrue(json.contains("SIEGE NIGHT") && !json.contains("Thanks"));

            InputBuffer older = get(connect("Clank"), "rac3-60-1");
            Assertions.assertEquals(12, older.readInt());
            Assertions.assertEquals("{\"schema\":1,\"name\":\"Veldin\",\"revision\":12,\"text\":{\"motd\":\"Hello\"}}",
                    new String(older.readRemainingBytes(), StandardCharsets.UTF_8));

            client.send(new UiPacket("vote", 1, "Fireflies"));
            InputBuffer notice = client.receive(Packets.UI);
            Assertions.assertEquals(Opcodes.Ui.NOTICE, Opcodes.Ui.get(notice.readUnsignedByte()));
            Assertions.assertEquals("Thanks", notice.readString());
        }

        @Test
        @DisplayName("A page past a limit refuses its file whole")
        void testPageLimits() throws IOException {
            write("rac3", "{\"schema\":1,\"revision\":18}");
            String toggle = "{\"kind\":\"toggle\",\"key\":\"t\",\"label\":\"T\",\"action\":\"server:t\"}";
            for (String items : List.of(
                    "",
                    toggle + "," + toggle,
                    "{\"kind\":\"text\"}",
                    "{\"kind\":\"text\",\"label\":\"T\",\"colour\":\"red\"}",
                    "{\"kind\":\"text\",\"label\":\"T\",\"look\":\"huge\"}",
                    "{\"kind\":\"button\",\"label\":\"B\"}",
                    "{\"kind\":\"button\",\"label\":\"B\",\"action\":\"open:c\"}",
                    "{\"kind\":\"button\",\"label\":\"B\",\"action\":\"game:kick\"}",
                    "{\"kind\":\"choice\",\"key\":\"c\",\"label\":\"C\",\"choices\":[],\"action\":\"server:c\"}",
                    "{\"kind\":\"choice\",\"key\":\"c\",\"label\":\"C\",\"choices\":[\"A\"],\"action\":\"game:find\"}",
                    "{\"kind\":\"number\",\"key\":\"n\",\"label\":\"N\",\"low\":5,\"high\":5,\"action\":\"server:n\"}",
                    "{\"kind\":\"number\",\"key\":\"n\",\"label\":\"N\",\"high\":10,\"value\":11,\"action\":\"server:n\"}",
                    "{\"kind\":\"input\",\"key\":\"i\",\"label\":\"I\",\"most\":201,\"action\":\"server:i\"}",
                    "{\"kind\":\"table\",\"columns\":[{\"width\":60},{\"width\":50}]}",
                    "{\"kind\":\"table\",\"columns\":[{\"width\":60}],\"rows\":[[\"a\",\"b\"]]}",
                    "{\"kind\":\"picture\",\"label\":\"P\"}")) {
                write("rac3-60-1", "{\"schema\":3,\"screens\":[{\"id\":\"a\",\"title\":\"A\",\"items\":[" + items + "]}]}");
                Client client = connect("Guest" + clients.size());
                Assertions.assertEquals(18, get(client, "rac3-60-1").readInt(), items);
                client.channel.close();
            }
            write("rac3-60-1", "{\"schema\":3,\"revision\":19,\"screens\":[{\"id\":\"a\",\"title\":\"A\",\"items\":[" + toggle + "]}]}");
            Assertions.assertEquals(19, get(connect("Last"), "rac3-60-1").readInt());
        }

        @Test
        @DisplayName("What is wrong with a page names its place")
        void testRefusalNamesThePlace() {
            String page = "{\"schema\":3,\"screens\":[{\"id\":\"vote\",\"title\":\"VOTE\",\"items\":["
                    + "{\"kind\":\"text\",\"label\":\"A\",\"align\":\"center\"},{\"kind\":\"text\",\"label\":\"B\",\"color\":\"#FFFFFF\"}]}]}";
            JsonParseException refused = Assertions.assertThrows(JsonParseException.class,
                    () -> MenuSchema.validate(MenuSchema.parse(page)));
            Assertions.assertEquals("page vote: item 2: invalid or repeated key color", refused.getMessage());
        }

        @Test
        @DisplayName("The server block never reaches clients")
        public void testServerBlockStays() throws IOException {
            write("rac3", "{\"schema\": 1, \"server\": {\"notices\": {\"vote\": \"Counted\"}}}");

            InputBuffer payload = get(connect("Ratchet"), "rac3-pal-1");

            payload.readInt();

            String json = new String(payload.readRemainingBytes(), StandardCharsets.UTF_8);

            Assertions.assertFalse(json.contains("notices"));
        }
    }

    @Nested
    @DisplayName("Action Tests")
    class ActionTests {

        @Test
        @DisplayName("A command-shaped action can only return its configured notice")
        void testActionIsOnlyANotice() throws IOException {
            write("rac3", """
                    {"schema":1,"server":{"notices":{"kick":"Just a notice"}}}
                    """);
            Client client = connect("Clank");
            get(client, "rac3-60-1");
            client.send(new UiPacket("kick", 1));
            InputBuffer payload = client.receive(Packets.UI);
            Assertions.assertEquals(Opcodes.Ui.NOTICE, Opcodes.Ui.get(payload.readUnsignedByte()));
            Assertions.assertEquals("Just a notice", payload.readString());
            Assertions.assertTrue(client.channel.isActive());
            client.send(new UiPacket("ban", 1));
            client.assertSilent();
        }

        @Test
        @DisplayName("An action the description names is answered with its notice")
        public void testNotice() throws IOException {
            write("rac3", "{\"schema\": 1, \"server\": {\"notices\": {\"vote\": \"Vote counted\"}}}");

            Client client = connect("Ratchet");

            get(client, "rac3-pal-1");
            client.send(new UiPacket("vote", 1));

            InputBuffer payload = client.receive(Packets.UI);

            Assertions.assertEquals(Opcodes.Ui.NOTICE, Opcodes.Ui.get(payload.readUnsignedByte()));
            Assertions.assertEquals("Vote counted", payload.readString());
        }

        @Test
        @DisplayName("An action without a notice, or before any description, gets no answer")
        public void testSilent() throws IOException {
            write("rac3", "{\"schema\": 1, \"server\": {\"notices\": {\"vote\": \"Vote counted\"}}}");

            Client early = connect("Ratchet");

            early.send(new UiPacket("vote", 1));
            early.assertSilent();

            Client client = connect("Clank");

            get(client, "rac3-pal-1");
            client.send(new UiPacket("other", 0));
            client.assertSilent();
        }
    }
}
