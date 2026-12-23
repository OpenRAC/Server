package com.openrac.common.database.results;

import java.util.UUID;

/**
 * One signed result as the hub stored it.
 * @param id The match.
 * @param issuer The server that signed it.
 * @param ended When the match ended, in milliseconds since 1970.
 * @param envelope The signed bytes.
 */

public record SignedResultRow(UUID id, String issuer, long ended, byte[] envelope) {}
