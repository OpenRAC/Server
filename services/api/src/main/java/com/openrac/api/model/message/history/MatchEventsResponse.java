package com.openrac.api.model.message.history;

import java.util.List;

/**
 * What a server noticed during a match.
 * @param integrityRounds The integrity checks.
 * @param integrity PASS, FAILED or UNKNOWN.
 * @param disconnects Who dropped out.
 * @param hostMigrations When the host changed.
 */

public record MatchEventsResponse(List<EventResponse> integrityRounds, String integrity, List<EventResponse> disconnects,
                                  List<EventResponse> hostMigrations) {}
