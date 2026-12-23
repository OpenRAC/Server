package com.openrac.hub.social.model;

/**
 * Public identity and recovery status returned by account lookup.
 * @param root The identity's key.
 * @param name The name it plays under.
 * @param id Its account number.
 * @param version The identity's revision.
 * @param revision The home's revision.
 * @param policy The revision of its recovery settings.
 * @param candidate The device waiting to replace the others, or empty.
 * @param ready When it may.
 * @param blocked Until when a veto keeps new requests out.
 * @param recovered When its devices were last replaced.
 * @param backup The sealed password backup, or empty.
 * @param hub This hub's key.
 * @param now This hub's time.
 * @param profile The signed list of its homes, or empty.
 * @param features What this hub offers.
 */

public record AccountInfo(String root, String name, long id, long version, long revision, long policy, String candidate, long ready, long blocked,
                          long recovered, String backup, String hub, long now, String profile, int features) {}
