package com.openrac.hub.social.model;

import java.util.Map;

/**
 * Public redirects and private status for confirmed contacts.
 * @param routes Where each friend moved to, as signed.
 * @param activity What each friend here is doing.
 */

public record Visit(Map<String, String> routes, Map<String, Activity> activity) {}
