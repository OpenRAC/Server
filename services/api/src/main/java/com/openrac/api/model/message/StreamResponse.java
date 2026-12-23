package com.openrac.api.model.message;

/**
 * Grants a subscription. The transport keeps the connection open after it.
 * @param ready Always true, a refusal is an error instead.
 * @param chat Whether the subscriber also receives live chat.
 */

public record StreamResponse(boolean ready, boolean chat) implements MessageResponse {}
