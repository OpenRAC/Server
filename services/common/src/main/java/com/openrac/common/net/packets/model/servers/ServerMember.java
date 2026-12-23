package com.openrac.common.net.packets.model.servers;

import com.openrac.common.net.packets.model.hello.DiscRegion;

import java.util.Map;

/**
 * One connected player, as its server or the hub sees it.
 * @param session Its session id, which distinguishes guests from each other.
 * @param account Its hub account, zero for a guest.
 * @param name Its display name.
 * @param ip Its numeric address.
 * @param playerKey Its verified public key, or empty.
 * @param version The client's version.
 * @param build The client's build label.
 * @param disc The disc it plays.
 * @param modSet The mod set it declared.
 * @param room The code of its room, or empty.
 * @param since When it connected, in Unix milliseconds.
 * @param roomSince When it entered its room, in Unix milliseconds.
 * @param rtt Its round trip in milliseconds.
 * @param jitter How much the round trip varies, in milliseconds.
 * @param udp Whether datagrams reach it.
 * @param udpSends Datagrams sent to it.
 * @param tcpFallback Movement sent to it over TCP instead.
 * @param sends Relay frames it sent.
 * @param received Relay frames sent to it.
 * @param drops Frames dropped, by reason.
 * @param integrity Where its game data check stands.
 * @param voice Voice frames it sent.
 * @param chat Chat messages it sent.
 * @param pings Team markers it sent.
 * @param away Whether its connection dropped and its seat waits.
 */

public record ServerMember(int session, long account, String name, String ip, String playerKey, String version, String build, DiscRegion disc, String modSet,
                           String room, long since, long roomSince, int rtt, int jitter, boolean udp, long udpSends, long tcpFallback, long sends,
                           long received, Map<String, Long> drops, String integrity, long voice, long chat, long pings, boolean away) {}
