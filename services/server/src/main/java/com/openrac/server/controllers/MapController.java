package com.openrac.server.controllers;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartyMap;
import com.openrac.server.game.session.Session;

import java.util.ArrayList;
import java.util.List;

/**
 * Offers the server's custom maps, keeps each room's map and passes on how far its members are
 * with the file. While the option is off it does nothing, so no session hears of maps. Everything
 * holds the membership lock, the monitor of {@link PartyController}.
 */

public final class MapController {
    private static volatile List<CustomMap> maps; // Null while the option is off.

    private MapController() {}

    /**
     * Turns custom maps on, or replaces the maps on offer and tells the players about it.
     * @param offered The maps.
     */

    public static void publish(List<CustomMap> offered) {
        synchronized (PartyController.class) {
            maps = List.copyOf(offered);

            for (Session session : SessionController.getSessions()) refresh(session);
        }
    }

    /**
     * Turns custom maps off.
     */

    public static void close() {
        maps = null;
    }

    /**
     * Sends a player that has just logged in or come back the maps and its ticket.
     * @param session The session, on the connection it plays on.
     */

    static void welcome(Session session) {
        synchronized (PartyController.class) {
            // Older games never hear of maps, nor do players not let in.
            if (maps == null || !session.getClient().hasExtension(CapabilityConstants.EXT_MAPS) || !AdmissionRules.isAdmitted(session)) return;

            // The format of map files is for one game so far.
            if (session.getClient().getGame() != OnlineGame.UP_YOUR_ARSENAL) return;

            sendOffer(session, listFor(session));
        }
    }

    /**
     * Sends a new offer when the maps are others than in the last one.
     * @param session A session.
     */

    static void refresh(Session session) {
        // Only a connection that had an offer takes another.
        if (maps == null || !session.getClient().hasMaps() || session.isAway()) return;

        List<CustomMap> current = listFor(session);

        // Most looks at the folder change nothing.
        if (!getNumbers(current).equals(session.getClient().getMaps().getOffered())) sendOffer(session, current);
    }

    /**
     * Lists the maps for one player: those on offer, and always the one of its room.
     * @param session The session.
     * @return The maps, at most as many as one offer holds.
     */

    private static List<CustomMap> listFor(Session session) {
        CustomMap own = getRoomMap(session);

        // A room keeps its map after the file is gone.
        if (own == null || maps.contains(own)) return maps;

        List<CustomMap> list = new ArrayList<>(maps.subList(0, Math.min(maps.size(), CustomMapConstants.MAX_OFFERED - 1)));

        list.add(own);

        return list;
    }

    /**
     * Sends an OFFER.
     * @param session The session.
     * @param offered The maps it lists.
     */

    private static void sendOffer(Session session, List<CustomMap> offered) {
        MapsPacket offer = new MapsPacket(Opcodes.Maps.OFFER);

        offer.writeBytes(session.getClient().getMaps().open());
        offer.writeUnsignedByte(offered.size());

        for (CustomMap map : offered) offer.append(map.serialize());

        session.getClient().getMaps().setOffered(getNumbers(offered));
        session.send(offer);
    }

    /**
     * Tells a newcomer or a returning member the room's map and how far the others are.
     * @param session The session, which has just been sent the party's INFO.
     * @param party Its party.
     */

    static void describe(Session session, Party party) {
        // Everybody else in the room plays the disc's map.
        if (maps == null || !session.getClient().hasMaps()) return;

        PartyMap room = party.getSettings().getMap();

        session.send(new MapsPacket(room.getId(), room.getNumber()));

        // Nobody downloads anything for the disc's maps.
        if (!room.isCustom()) return;

        for (Session member : party.getMembers()) if (member != session) session.send(MapsPacket.createMember(member.getId(), room.getState(member)));
    }

    /**
     * Sets a room's map for as long as the room lives. A refusal repeats the map the room has, so
     * the host never waits for an answer.
     * @param session The session asking.
     * @param number The map's number.
     */

    public static void setRoomMap(Session session, int number) {
        synchronized (PartyController.class) {
            Party party = HostController.requireHost(session);

            // The session was told why not.
            if (party == null) return;

            PartyMap room = party.getSettings().getMap();
            CustomMap map = maps == null ? null : CustomMap.find(maps, number);

            // The host hears what the room plays instead.
            if (map == null || !canPlay(party, map)) {
                Log.info("Party " + party.getCode() + " keeps map " + room.getNumber() + ", " + number + " was refused.");
                session.send(new MapsPacket(room.getId(), room.getNumber()));
                return;
            }

            room.setMap(map);
            // A seat asked for before was for another map.
            party.getSettings().revise();
            party.broadcast(new MapsPacket(room.getId(), number));

            Log.info("Party " + party.getCode() + " plays map " + map.getLabel() + " (" + number + ").");
        }
    }

    /**
     * @param party A party.
     * @param map A map the server offers.
     * @return Whether the party may still choose it: before its match, with members who all can
     * download it, and with no settings yet that name another level.
     */

    private static boolean canPlay(Party party, CustomMap map) {
        // Only one game has custom maps, and a room keeps its own.
        if (!party.getRelay().hasRules() || party.getSettings().getMap().isCustom() || party.getState() != MatchState.STAGING) return false;

        int level;

        synchronized (party) {
            level = party.getRelay().getRules().getMap();
        }

        // Zero means the host has sent no settings yet.
        if (level != 0 && level != map.header().base()) return false;

        return party.getMembers().stream().allMatch(member -> member.getClient().hasMaps());
    }

    /**
     * Notes how far a member is with the room's map and tells the others.
     * @param session The member.
     * @param number The map it means.
     * @param state Its state.
     */

    public static void setProgress(Session session, int number, int state) {
        synchronized (PartyController.class) {
            Party party = session.getParty();

            // It may have left while the packet was on its way.
            if (party == null) return;

            PartyMap room = party.getSettings().getMap();

            // Only the room's own map matters, and only news.
            if (!room.isCustom() || room.getNumber() != number || !room.update(session, state)) return;

            MapsPacket news = MapsPacket.createMember(session.getId(), state);

            for (Session member : party.getMembers()) if (member != session) member.send(news);
        }
    }

    /**
     * Finds the session a ticket belongs to.
     * @param ticket The ticket a download gave.
     * @return The session, connected and still let in, or null.
     */

    static Session findByTicket(byte[] ticket) {
        synchronized (PartyController.class) {
            for (Session session : SessionController.getSessions())
                // A player who dropped or was banned downloads nothing.
                if (session.getClient().getMaps().isTicket(ticket)) return session.isAway() || !AdmissionRules.isAdmitted(session) ? null : session;

            return null;
        }
    }

    /**
     * Finds a file a player may download.
     * @param session The player.
     * @param digest The file's SHA-256.
     * @return The map, or null.
     */

    static CustomMap find(Session session, byte[] digest) {
        synchronized (PartyController.class) {
            return maps == null ? null : CustomMap.find(listFor(session), digest);
        }
    }

    /**
     * @return Whether this server has custom maps at all.
     */

    public static boolean isOpen() {
        return maps != null;
    }

    /**
     * @return The maps on offer.
     */

    public static List<CustomMap> getOffered() {
        List<CustomMap> offered = maps;

        return offered == null ? List.of() : offered;
    }

    /**
     * @return The maps rooms play now, which stay in memory after their files are gone.
     */

    public static List<CustomMap> getUsed() {
        return PartyController.getParties().stream().map(party -> party.getSettings().getMap().getMap()).filter(map -> map != null).distinct().toList();
    }

    /**
     * @param session A session.
     * @return The custom map of its room, or null.
     */

    private static CustomMap getRoomMap(Session session) {
        Party party = session.getParty();

        return party == null ? null : party.getSettings().getMap().getMap();
    }

    /**
     * @param list Some maps.
     * @return Their numbers, in order.
     */

    private static List<Integer> getNumbers(List<CustomMap> list) {
        return list.stream().map(CustomMap::number).toList();
    }
}
