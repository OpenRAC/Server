package com.openrac.hub.social.model;

/**
 * An outstanding delivery retained until the destination acknowledges it.
 * @param root The identity.
 * @param revision The home revision it carries.
 * @param target The mirror's address.
 * @param record The signed image.
 */

public record MirrorDelivery(String root, long revision, String target, String record) {}
