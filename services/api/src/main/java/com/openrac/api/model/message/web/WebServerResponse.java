package com.openrac.api.model.message.web;

import java.util.List;

/**
 * A listed game server.
 * @param name Its name, or its region and id when unnamed.
 * @param region Its region.
 * @param official Whether the operator runs it.
 * @param players Everyone connected, guests included.
 * @param capacity The most players per server.
 * @param roster The players the reader may see.
 */

public record WebServerResponse(String name, String region, boolean official, int players, int capacity, List<WebRosterResponse> roster) {}
