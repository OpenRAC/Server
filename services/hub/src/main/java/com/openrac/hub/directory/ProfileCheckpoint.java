package com.openrac.hub.directory;

import java.util.Map;

/**
 * Public checkpoint data, including the last claim's authorization.
 * @param profile The profile.
 * @param devices Each device's chain of authorizations.
 * @param author The chain behind the device that claimed the name.
 */

record ProfileCheckpoint(Profile profile, Map<String, String> devices, String author) {}
