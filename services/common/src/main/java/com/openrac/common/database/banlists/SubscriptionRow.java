package com.openrac.common.database.banlists;

/**
 * One subscribed ban list, with its last good copy. Only the serial survives a removal or a new key.
 * @param issuer The publisher's stable name.
 * @param url Where the list is downloaded.
 * @param publicKey The pinned signing key.
 * @param generation Counts every change, so a download that began earlier cannot win.
 * @param serial The newest accepted revision.
 * @param document The signed list, or null before the first download.
 * @param etag What the publisher called that copy, or null.
 * @param lastFetch When it was last asked, zero for never, in milliseconds since 1970.
 * @param lastSuccess When it last answered correctly, zero for never.
 * @param outcome How the last download ended.
 */

public record SubscriptionRow(String issuer, String url, String publicKey, long generation, long serial, String document, String etag,
                              long lastFetch, long lastSuccess, String outcome) {}
