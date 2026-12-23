package com.openrac.api.model.message.network;

/**
 * What an open event stream receives twice a second.
 * @param traffic What the local server is moving.
 * @param online Whether the hub answers.
 * @param players Players in the lobby and on every server.
 * @param games Open rooms.
 * @param servers Registered servers.
 */

public record PulseResponse(TrafficResponse traffic, boolean online, int players, int games, int servers) {}
