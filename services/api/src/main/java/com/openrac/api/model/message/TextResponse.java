package com.openrac.api.model.message;

/**
 * A plain text body, for scrapers that do not read JSON.
 * @param type The content type.
 * @param text The body.
 */

public record TextResponse(String type, String text) implements MessageResponse {}
