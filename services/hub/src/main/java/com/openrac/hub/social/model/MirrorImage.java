package com.openrac.hub.social.model;

/**
 * A signed home revision addressed to one mirror. The components are the record's format.
 * @param target The mirror's address.
 * @param root The identity.
 * @param revision The home's revision.
 * @param identity The identity's revision.
 * @param profile The signed list of homes.
 * @param blob The signed address book.
 * @param backup The sealed password backup.
 * @param candidate The device waiting to replace the others.
 * @param ready When it may.
 * @param blocked Until when a veto keeps new requests out.
 * @param recovered When the devices were last replaced.
 * @param decision The last signed recovery decision.
 * @param removed Whether this mirror no longer has the home.
 */

public record MirrorImage(String target, String root, long revision, long identity, String profile, String blob, String backup, String candidate,
                          long ready, long blocked, long recovered, String decision, boolean removed) {}
