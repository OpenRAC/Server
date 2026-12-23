package com.openrac.api;

import org.junit.jupiter.api.Assertions;

import com.openrac.api.utils.JsonUtils;
import com.openrac.common.net.packets.model.events.CompletedMatch;
import com.openrac.common.net.packets.model.events.EventEntry;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.MatchParticipant;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.menus.UiMenu;
import com.openrac.common.net.packets.model.menus.UiMenuRequest;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.net.packets.model.social.ClanSummary;
import com.openrac.common.net.packets.model.social.MirrorSummary;
import com.openrac.common.net.packets.model.social.RecoverySummary;
import com.openrac.common.net.packets.model.social.SocialReply;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A hub with one server, whose only player is in a room. Closing the room completes its match and
 * leaves a server that takes no commands.
 */

public final class BusyHub extends SilentHub {
    private static final int SERVER = 1;
    private static final long PLAYER = 2;
    private static final int SESSION = 9;
    private static final long LAST_OPENING_EVENT = 2;
    private static final int CAPABILITIES = AdminConstants.TELEMETRY_V1 | AdminConstants.UI_DESCRIPTIONS;
    private boolean roomOpen = true;
    private long lastCursor;

    /**
     * @param after The last event the API stored.
     * @return The server, two events at first, and the completed match once the room is closed.
     */

    @Override
    public NetworkSnapshot snapshot(long after) {
        lastCursor = after;
        long now = System.currentTimeMillis();
        ServerRoom room = new ServerRoom("ABCDEF", "rac3-60-1", 44, 2, SESSION, 1, MatchState.STARTED, 8, "", "", now - 5000);
        return new NetworkSnapshot(BOOT, List.of(createServer(room, now)), List.of(), createEvents(room, after, now));
    }

    /**
     * @param request The registration whose menus staff open.
     * @return A menu file with a private block, which must never reach staff.
     */

    @Override
    public UiMenus menus(UiMenuRequest request) {
        Assertions.assertEquals(BOOT, request.boot());
        Assertions.assertEquals(SERVER, request.server());
        String file = JsonUtils.toJson(Map.of("schema", 1, "server", Map.of("notices", Map.of("help", "private"))));
        return new UiMenus(List.of(new UiMenu("rac3", "FILE", "VALID", 0, file)), false);
    }

    /**
     * @param request What staff ask about clans, recoveries and mirrors.
     * @return One of each, or a refusal for a revision that has moved on.
     */

    @Override
    public SocialReply social(SocialRequest request) {
        // Revision two belongs to a different candidate.
        if (request.revision() > 1) return new SocialReply("STALE_REVISION");

        return new SocialReply("OK", List.of(new ClanSummary(2, "Bolts", 1, 2, List.of(PLAYER), 0, "")),
                List.of(new RecoverySummary(2, 1, "WAITING", "TRUSTEES", 3, Instant.now().toString(), null, null)),
                List.of(new MirrorSummary(PlayerKeys.hash("mirror"), "UNKNOWN", 0, null, null, 0)));
    }

    /**
     * Ends the room's match, and the server's support for commands with it.
     */

    public void closeRoom() {
        roomOpen = false;
    }

    /**
     * @param room The player's room.
     * @param now The current time in milliseconds.
     * @return The server as the hub reports it.
     */

    private ServerSnapshot createServer(ServerRoom room, long now) {
        ServerMember player = new ServerMember(SESSION, PLAYER, "Player", StaffTestBase.PEER, "", "1", "", DiscRegion.PAL, "NONE", room.code(), now, now,
                7, 1, true, 8, 2, 10, 8, Map.of("INVALID", 5L), "MISMATCH", 3, 2, 1, false);
        ServerReport report = new ServerReport(100, 1, false, List.of(player), roomOpen ? List.of(room) : List.of(), List.of());
        int capabilities = roomOpen ? CAPABILITIES | AdminConstants.ACTIONS : CAPABILITIES;
        return new ServerSnapshot(SERVER, "Test", "LOCAL", StaffTestBase.PEER, 7770, "1", capabilities, false, 1, 1, now, report);
    }

    /**
     * @param room The player's room.
     * @param after The last event the API stored.
     * @param now The current time in milliseconds.
     * @return The events after that one.
     */

    private List<EventEntry> createEvents(ServerRoom room, long after, long now) {
        if (after == 0) return List.of(
                new EventEntry(1, SERVER, new ServerEvent(EventKind.REFUSAL, room.code(), PLAYER, SESSION, "INVALID", "OTHER", 5, 0, now)),
                new EventEntry(2, SERVER, new ServerEvent(EventKind.INTEGRITY, room.code(), PLAYER, SESSION, "MISMATCH", "", 1, 1, now)));
        if (roomOpen || after != LAST_OPENING_EVENT) return List.of();

        CompletedMatch match = new CompletedMatch(room.game(), room.map(), room.mode(), 60_000, List.of(new MatchParticipant(PLAYER, "Player")));
        return List.of(new EventEntry(3, SERVER, new ServerEvent(EventKind.ROOM, room.code(), PLAYER, SESSION, "COMPLETED", "", 1, 0, now, match)));
    }

    /**
     * @return The last event the API said it had stored.
     */

    public long getLastCursor() {
        return lastCursor;
    }
}
