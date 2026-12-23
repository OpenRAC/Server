package com.openrac.server.game.ui;

import com.google.gson.JsonParseException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.net.schema.JsonFields;
import com.openrac.common.net.schema.MenuSchema;
import com.openrac.server.Client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * What a host's description file may hold, and which parts of it reach a client.
 */

@DisplayName("Ui Description")
class UiDescriptionTests extends MenuFixture {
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
                () -> MenuSchema.validate(JsonFields.parse(page)));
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
