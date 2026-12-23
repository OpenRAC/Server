package com.openrac.api.model.message.network;

import com.openrac.api.model.message.Unwrapped;
import com.openrac.common.net.packets.model.hello.DiscRegion;

import java.util.Map;

/**
 * One player online right now.
 * @param server The server's registration, zero at the hub.
 * @param session Its session there.
 * @param account Its account, zero for a guest.
 * @param handle What a kick names: the account, or the guest's session.
 * @param name The name it plays under.
 * @param ip Its address, masked unless revealed.
 * @param playerKey Its public key.
 * @param disc The disc's code.
 * @param discName The disc's name.
 * @param version Its game version.
 * @param build Its launcher build.
 * @param modSet The mod set's code.
 * @param modSetName The mod set's name.
 * @param location The server it is on, absent at the hub.
 * @param since When it connected.
 * @param room The room it is in, absent in the lobby.
 * @param roomSince When it joined the room.
 * @param rtt Its round trip in milliseconds, -1 before the first.
 * @param jitter How much that varies.
 * @param udp Whether datagrams reach it.
 * @param udpSends Datagrams sent to it.
 * @param tcpFallback Messages that took the slower path.
 * @param sends Messages sent to it.
 * @param received Messages it sent.
 * @param drops Messages the server refused, by reason.
 * @param integrity How its last integrity check ended.
 * @param voice Voice frames it sent.
 * @param chat Chat messages it sent.
 * @param pings Map pings it sent.
 * @param away Whether it lost its connection and may still return.
 */

public record SessionResponse(int server, int session, long account, String handle, String name, String ip, String playerKey, DiscRegion disc,
                              String discName, String version, String build, String modSet, String modSetName,
                              @Unwrapped SessionServerResponse location, String since, String room, String roomSince, int rtt, int jitter,
                              boolean udp, long udpSends, long tcpFallback, long sends, long received, Map<String, Long> drops, String integrity,
                              long voice, long chat, long pings, boolean away) {}
