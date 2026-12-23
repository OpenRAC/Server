package com.openrac.hub.social.model;

/**
 * A delivered invitation with its sender and expiry.
 * @param from The sender.
 * @param id The number to answer with.
 * @param kind What it invites to.
 * @param text An address or a clan's name.
 * @param expires When it is forgotten.
 */

public record Note(Person from, String id, InvitationKind kind, String text, long expires) {}
