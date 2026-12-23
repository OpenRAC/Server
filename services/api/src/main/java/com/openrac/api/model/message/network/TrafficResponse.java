package com.openrac.api.model.message.network;

import java.util.List;

/**
 * The local server's traffic, never its contents.
 * @param speakers Who is talking.
 * @param incoming Bytes per second from players.
 * @param outgoing Bytes per second to players.
 * @param local Whether a server runs in this process at all.
 * @param udp Whether datagrams are counted too.
 */

public record TrafficResponse(List<String> speakers, long incoming, long outgoing, boolean local, boolean udp) {}
