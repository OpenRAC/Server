package com.openrac.api.model.message;

/**
 * Which release answers, and which contract it follows.
 * @param version The release.
 * @param api The contract's version.
 */

public record VersionResponse(String version, String api) implements MessageResponse {}
