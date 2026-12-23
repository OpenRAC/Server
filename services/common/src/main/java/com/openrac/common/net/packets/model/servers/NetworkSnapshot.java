package com.openrac.common.net.packets.model.servers;

import com.openrac.common.net.packets.model.events.EventEntry;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;

import java.util.List;

/**
 * What the hub tells the API about the whole network.
 * @param boot The hub lifetime the event cursor belongs to.
 * @param servers Every listed server with its last report.
 * @param logins Players signed in at the hub.
 * @param events Events since the API's cursor.
 * @param actions Actions from games that wait for the API's decision.
 */

public record NetworkSnapshot(String boot, List<ServerSnapshot> servers, List<ServerMember> logins, List<EventEntry> events, List<ActionSubmission> actions) {
    /**
     * Creates a snapshot without pending game actions.
     * @param boot The hub lifetime the event cursor belongs to.
     * @param servers Every listed server with its last report.
     * @param logins Players signed in at the hub.
     * @param events Events since the API's cursor.
     */

    public NetworkSnapshot(String boot, List<ServerSnapshot> servers, List<ServerMember> logins, List<EventEntry> events) {
        this(boot, servers, logins, events, List.of());
    }
}
