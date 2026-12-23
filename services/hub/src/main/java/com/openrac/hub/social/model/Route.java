package com.openrac.hub.social.model;

/**
 * Public destination signed by the recovery key.
 * @param root The identity that moved.
 * @param version The home revision it continues at.
 * @param hub The new hub's key.
 * @param device The device that carries the home over.
 * @param address The new hub's address.
 */

public record Route(String root, long version, String hub, String device, String address) {}
