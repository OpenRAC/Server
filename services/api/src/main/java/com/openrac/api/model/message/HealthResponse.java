package com.openrac.api.model.message;

/**
 * Whether the service and what it depends on work, without addresses or credentials.
 * @param api Always UP, it answered.
 * @param db UP, DOWN, or MEMORY without PostgreSQL.
 * @param hub Whether the hub answered lately.
 */

public record HealthResponse(String api, String db, String hub) implements MessageResponse {}
