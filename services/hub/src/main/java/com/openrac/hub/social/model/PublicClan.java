package com.openrac.hub.social.model;

/**
 * The clan identity visible to other players.
 * @param id The clan's number.
 * @param name Its name.
 * @param leaderId The leader's account.
 * @param leader The leader's name.
 */

public record PublicClan(long id, String name, long leaderId, String leader) {}
