package com.openrac.api.model.message.network;

import com.openrac.api.model.message.MessageResponse;

import java.util.Map;

/**
 * One registered server.
 * @param id Its registration, until it registers again.
 * @param name Its name.
 * @param region Its region.
 * @param host Where players connect, masked when it is a bare address.
 * @param port The port there.
 * @param version Its version.
 * @param capabilities What it can do, one bit each.
 * @param official Whether the network runs it.
 * @param scope Its registration across restarts.
 * @param adminActions Whether staff can act there.
 * @param players How many players it reported.
 * @param rooms How many rooms it reported.
 * @param lastReport When it last reported, absent before the first.
 * @param uptime How long it has run, absent before the first report.
 * @param load How busy its machine is, absent before the first report.
 * @param draining Whether it takes no new rooms, absent before the first report.
 * @param rtt How far away its players are.
 * @param udpSends Datagrams it sent.
 * @param tcpFallback Messages that took the slower path.
 * @param fallbackRate The slower path's share.
 * @param refusals Messages it refused, by reason.
 */

public record ServerResponse(int id, String name, String region, String host, int port, String version, int capabilities, boolean official,
                             String scope, boolean adminActions, int players, int rooms, String lastReport, Long uptime, Double load,
                             Boolean draining, RoundTrips rtt, long udpSends, long tcpFallback, double fallbackRate, Map<String, Long> refusals)
        implements MessageResponse {
    /**
     * Round trips in milliseconds, -1 without samples.
     * @param samples How many players were measured.
     * @param p50 What half of them stay under.
     * @param p95 What 95 of 100 stay under.
     * @param p99 What 99 of 100 stay under.
     */

    public record RoundTrips(int samples, int p50, int p95, int p99) {}
}
