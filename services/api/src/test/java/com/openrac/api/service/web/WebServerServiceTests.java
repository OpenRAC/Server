package com.openrac.api.service.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.TestIdentity;
import com.openrac.api.WebTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which players a public roster names.
 */

@DisplayName("Public servers")
class WebServerServiceTests extends WebTestBase {
    @Test
    @DisplayName("A public roster requires profile and last seen permission and never identifies hidden sessions")
    void testRoster() {
        register("Nick");
        bindNick();
        TestIdentity.nick().createClan(directory, "Fireflies,FIREF", now);

        // Nick keeps the initial settings.
        JsonObject initial = get("me").getAsJsonObject("privacy");
        Assertions.assertEquals("public", initial.get("lastSeen").getAsString());
        Assertions.assertEquals("private", initial.get("matches").getAsString());
        StaffGrants.grant(storage, 1, Role.MODERATOR);
        String nick = bearer;

        register("Clank");
        bindClank();
        request(200, "PATCH", "me", Map.of("profile", "friends", "lastSeen", "friends"));
        post("me/friends", Map.of("name", "Nick"));
        String clank = bearer;

        servers = List.of(createServer(1, List.of(1L, 2L, 1L, 0L, 999L)), createServer(2, List.of(2L)));
        api.poll();
        bearer = "";

        JsonObject lobby = get("servers?limit=1").getAsJsonArray("items").get(0).getAsJsonObject();
        Assertions.assertEquals(Set.of("name", "region", "official", "players", "capacity", "roster"), lobby.keySet());
        Assertions.assertEquals(5, lobby.get("players").getAsInt());
        Assertions.assertEquals(1, getRoster().size());
        JsonObject shown = getRoster().get(0).getAsJsonObject();
        Assertions.assertEquals(Set.of("account", "name", "tag", "role", "clanTag"), shown.keySet());
        Assertions.assertEquals("Nick", shown.get("name").getAsString());
        Assertions.assertEquals("moderator", shown.get("role").getAsString());
        Assertions.assertEquals("FIREF", shown.get("clanTag").getAsString());
        Assertions.assertEquals(get("players/Nick").get("tag"), shown.get("tag"));
        Assertions.assertTrue(get("servers?cursor=1").getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("roster").isEmpty());
        bearer = nick;
        Assertions.assertEquals(1, getRoster().size());
        request(200, "PUT", "me/friends/2", null);
        Assertions.assertEquals(2, getRoster().size());
        Assertions.assertEquals("Clank", getRoster().get(0).getAsJsonObject().get("name").getAsString());

        // Hiding either the profile or the last visit hides the player.
        bearer = clank;
        request(200, "PATCH", "me", Map.of("profile", "public", "lastSeen", "private"));
        bearer = nick;
        Assertions.assertEquals(1, getRoster().size());
        bearer = clank;
        request(200, "PATCH", "me", Map.of("profile", "private", "lastSeen", "public"));
        Assertions.assertEquals(2, getRoster().size());
        bearer = nick;
        Assertions.assertEquals(1, getRoster().size());
    }

    @Test
    @DisplayName("A clan tag on the roster opens that clan, also when two clans share it")
    void testSharedClanTag() {
        register("Nick");
        bindNick();
        TestIdentity.nick().createClan(directory, "Fireflies,FIREF", now);
        register("Clank");
        bindClank();
        TestIdentity.clank().createClan(directory, "Firefoxes,FIREF", now);
        servers = List.of(createServer(1, List.of(1L, 2L)));
        api.poll();
        JsonArray roster = getRoster();
        Assertions.assertEquals(2, roster.size());

        for (JsonElement entry : roster) {
            JsonObject player = entry.getAsJsonObject();
            JsonArray members = get("clans/" + player.get("clanTag").getAsString().replace("#", "%23")).getAsJsonArray("members");
            Assertions.assertEquals(player.get("name"), members.get(0).getAsJsonObject().get("name"));
        }
    }

    @Test
    @DisplayName("Roster filtering and sorting precede the 32 player limit")
    void testRosterLimit() {
        List<Long> members = new ArrayList<>();
        for (int i = 49; i >= 10; i--) members.add(accounts.getAccounts().insert("Player" + i, "unused").id());
        storage.refreshImmediately();
        storage.getSql().update("INSERT INTO web_profiles SELECT id, 'public', 'private', 'private', true, '' FROM accounts WHERE name = 'Player10'");
        servers = List.of(createServer(1, members));
        api.poll();
        JsonArray list = getRoster();
        Assertions.assertEquals(32, list.size());
        for (int i = 0; i < list.size(); i++)
            Assertions.assertEquals("Player" + (11 + i), list.get(i).getAsJsonObject().get("name").getAsString());
    }

    /**
     * @param id The server's number.
     * @param players The accounts on it. A zero is a guest.
     * @return A registration whose own names are not to be trusted.
     */

    private ServerSnapshot createServer(int id, List<Long> players) {
        List<ServerMember> members = new ArrayList<>();

        for (long player : players)
            members.add(new ServerMember(600 + members.size(), player, "Untrusted", "192.0.2.91", "", "1", "", DiscRegion.PAL, "NONE", "",
                    now, now, 0, 0, true, 0, 0, 0, 0, Map.of(), "", 0, 0, 0, false));

        return new ServerSnapshot(id, "Lobby", "LOCAL", "192.0.2.92", 7770, "1", AdminConstants.TELEMETRY_V1, true, members.size(), 0, now,
                new ServerReport(100, 1, false, members, List.of(), List.of()));
    }

    /**
     * @return The first server's roster as the current browser sees it.
     */

    private JsonArray getRoster() {
        return get("servers").getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("roster");
    }
}
