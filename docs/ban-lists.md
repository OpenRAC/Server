# Signed ban lists

A subscription applies to one hub and its regions that accept admin actions. The API
fetches complete account restrictions from each publisher. The hub and the API project
verified copies into the existing admission and mute policy. The subscription cache
contains signed documents. Local bans, mutes, device blocks and IP rules remain local.

## Publisher format

Serve a UTF-8 JSON object at a stable HTTPS URL. Here is the unsigned `list` object
with illustrative timestamps and a public account root.

```json
{"issuer":"league","serial":42,"issuedAt":1800000000,"expiresAt":1800086400,"entries":[{"account":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","action":"BAN","reason":"Repeated harassment","startsAt":1799999900,"duration":7200,"appeal":"Contact league moderators","revoked":false}]}
```

1. Use the exact member order above, including the order inside each entry. Preserve
   the entries' array order. Use decimal integers, lower-case JSON booleans and
   compact JSON without whitespace, BOM or final newline. Use literal UTF-8 with
   no Unicode normalization. Escape a quote and backslash as `\"` and `\\`. Encode
   U+2028 and U+2029 as `\u2028` and `\u2029`. Control characters are forbidden.
2. Sign the UTF-8 bytes of `openrac-ban-list-v1:` immediately followed by the
   unsigned object with Ed25519. Encode the 64 signature bytes as lower-case hex.
3. Publish `{"list":<unsigned object>,"signature":"<128 hex digits>"}` with the
   placeholders replaced and the same canonical encoding. The Java reference
   encoder is `com.openrac.hub.moderation.banlist.BanList.sign(ServerKey)`.
   Keep the publisher's private key offline and distribute its raw public key
   to operators over a separate trusted channel.

The issuer matches `[a-z][a-z0-9_-]{0,63}`. Use a positive, increasing signed
64-bit serial per issuer across all signing keys. All timestamps are positive
Unix seconds through year 9999 UTC. Issue at or before the present, expire
strictly after issuance and renew before expiry. Keep clocks synchronized.

Each entry names a 64-character lower-case hex Ed25519 **account root**.
Numeric hub IDs, device keys, install identifiers and IP addresses are outside
this format. Use one entry per root and action. Use `BAN` for admission,
`MUTE_CHAT` for text or `MUTE_VOICE` for voice. Supply a nonblank reason and
appeal instructions, each up to 512 UTF-16 code units. Avoid private details.
Keep `startsAt` at or before issuance. A positive `duration` in seconds ends
the restriction at `startsAt + duration`, capped at document expiry. Keep
the original start when renewing a list. A higher serial releases the entry
by omission or with `revoked: true`. A subsequent active entry can reinstate it.

## Fetches and recovery

The API checks for due work every five seconds and fetches independent lists
concurrently every ten minutes. It allows eight subscriptions and 256 entries
per list to leave space in the service policy packet for local rules. Each
response is limited to 1 MiB with a 15-second timeout. Redirects, URL credentials,
queries and fragments are disabled. Allow outbound HTTPS only to intended
publishers in the API host's network policy.

An accepted ETag becomes the next `If-None-Match`. A matching 304 or an identical
200 confirms the cached document without extending its signed lifetime. A new
document must advance the serial. Failures mark the subscription stale immediately.
The last verified copy still applies up to its signed deadlines. A pending,
expired or revoked subscription is also stale, as is a copy without a successful
check for 20 minutes. Each refresh records its outcome in the administrative audit.

The hub runs Flyway V40. Use PostgreSQL for persistent subscriptions and serial
history. The API and hub recheck signatures when loading policies after a restart.
Without PostgreSQL, the API's in-memory subscriptions, revocations and audit
disappear when the API stops. Regions can enforce already received deadlines
during an outage. New decisions reach them when the administrative link recovers.

## Official hub publication

Set `OFFICIAL_HUB=true` on the official hub. Set `BAN_LIST_AUTHORITIES` on
the hub and API to the same comma-separated `issuer=publicKey` pairs. The hub
checks its own allowlist. An empty allowlist with official mode enabled
publishes no servers. The default private hub keeps its existing publication
behavior. The `OFFICIAL_SERVER_KEY` credential controls the region badge
independently of this rule.

A region must enable `ADMIN_ACTIONS=true` and acknowledge the hub's current
policy on its TLS registration. The hub publishes the region only while
at least one approved subscription has a fresh, signature-verified copy
and no local exceptions. A signed empty list qualifies. Each region follows
the hub's shared subscriptions. A receipt confirms application by a cooperating
server and cannot attest to the behavior of a modified game server.

A failed fetch, exception, key rotation, revocation or removal can disqualify
the last eligible source. When the hub receives that policy, it removes the
region from both REGIONS and SERVERS, keeping its admin connection active.
An expired listing also disappears on the hub's one-second sweep without API
contact. When eligibility returns the hub publishes the region after a new
receipt. A confirmed unchanged policy needs no new receipt during a refresh.

Upgrade the hub and API together. A legacy API supplies no eligibility claims.
A legacy region without admin actions can still register but remains hidden
on official hubs. The [operator protocol](protocol.md#operator-link-and-telemetry)
uses the existing authenticated command and reply frames.
