package com.openrac.hub.social.model;

/**
 * A directory entry with visibility filtered for the requester.
 * @param root The identity's key.
 * @param name The name it plays under.
 * @param id Its account number, or 0.
 * @param since When the friendship began, or 0.
 * @param online Whether the requester may see it online.
 */

public record Person(String root, String name, long id, long since, boolean online) {}
