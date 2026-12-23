# Signed ban lists

A subscription applies to one hub and its regions that accept admin actions. The API
fetches complete account restrictions from each publisher. The hub and the API project
verified copies into the existing admission and mute policy. The subscription cache
contains signed documents. Local bans, mutes, device blocks and IP rules remain local.

## Subscribe and inspect

Start the hub before its [admin API](admin.md). Use one API per hub. A viewer
can inspect subscriptions, previews and exceptions. Only owners with `SETTINGS`
can change them or read source URLs. Every mutation requires a reason. The API
uses the existing admin session, mutation header and append-only audit.

Run [the CLI](../scripts/ban-lists.py) from the repository root with Python 3.10+
and TLS 1.3. On macOS use a TLS-capable Python installation if the system Python
lacks TLS 1.3. For the private self-signed API, securely copy its public leaf
certificate from `data/tls/api/public/cert.pem` to the operator machine. Verify
the certificate with the API operator before trusting it. For a public CA and a
matching host, omit `--pin` and set `--api https://admin.example.org:7180`.

The default origin is `https://127.0.0.1:7180`. Supply a current admin session
token at the hidden prompt or through `OPENRAC_ADMIN_TOKEN` in a private service
environment. To sign in for one command, put `--user NAME` before the command
and enter the password and TOTP for an enrolled administrator. The CLI logs out
that temporary session on completion. Keep tokens and passwords out of command
arguments. Use `--json` for machine-readable list output.

For an interactive administration screen, run
`python3 scripts/ban-lists.py --pin "$PIN" --user NAME --interactive`.
Enter `help` to see commands. Press Enter to refresh, type `status league` or
`preview league` to inspect a subscription and `quit` to leave. Commands
also work individually as shown below.

```sh
# Set PIN to the trusted API leaf file and KEY to the publisher's public key.
python3 scripts/ban-lists.py --pin "$PIN" add league https://league.example/bans.json "$KEY" --reason "Approved league policy"
python3 scripts/ban-lists.py --pin "$PIN" list
python3 scripts/ban-lists.py --pin "$PIN" status league
python3 scripts/ban-lists.py --pin "$PIN" preview league
```

The status screen shows the last attempt, highest accepted serial and eligibility.
A new source starts `PENDING`. Check `lastResult`, `lastSuccess` and `expiresAt`
before relying on it. The preview shows the last verified snapshot, including
expired and revoked entries. An empty preview can also mean that the first fetch
has yet to succeed. A preview's `active` field describes that issuer alone.
Policy distribution can lag while the hub is unavailable. Check the dashboard's
`POLICY_PENDING` alert and the hub's `SERVER_PUBLISHED` and `SERVER_WITHDRAWN` logs.

## Conflicts, appeals and changes of trust

A ban from any issuer denies admission. Chat and voice mutes are independent.
The longest applicable deadline wins for each action. Release by one issuer
cannot remove another issuer's restriction or a local decision. The regular
`/v1/bans` resource manages local decisions only. Shared entries go through
the same policy on login, token checks, session updates and resume.

For a local appeal, exempt a specific account root from one issuer. The
exception suppresses that issuer's actions for that root across refreshes and
key rotations until restored or unsubscribed. Local rules still apply. A list
with exceptions does not count toward official publication.

```sh
python3 scripts/ban-lists.py --pin "$PIN" exempt league "$ROOT" --reason "Appeal allowed locally"
python3 scripts/ban-lists.py --pin "$PIN" exceptions league
python3 scripts/ban-lists.py --pin "$PIN" restore league "$ROOT" --reason "Review complete"
```

For planned rotation, obtain the new key separately and arrange for the next
serial to exceed the previous one. Update approved pairs on both services and
restart them for configuration changes. Rotating the pin clears the old copy
and ETag immediately. The next fetch uses the new key. A planned rotation
affects only that issuer. For a compromised authority, revoke the key first.
Revocation permanently disables the key across all issuers on this hub,
withdraws their decisions and stops their fetches. Recovery requires a
different pin. Protect the PostgreSQL backup containing this revocation state.

```sh
python3 scripts/ban-lists.py --pin "$PIN" revoke "$KEY" --reason "Issuer reported compromise"
python3 scripts/ban-lists.py --pin "$PIN" rotate league "$NEW_KEY" --reason "Replacement confirmed"
python3 scripts/ban-lists.py --pin "$PIN" remove league --reason "Retired subscription"
```

Removal drops this issuer's cache, exceptions and policy contribution. The
serial floor survives rotation, revocation and removal. Resubscribing needs a
higher signed revision. A delayed response from before a change is discarded.

## API resources

See the [v1 contract](api/openapi.yaml) for request bodies and pagination.
Each change is audited in the same transaction. Filter the audit by issuer
or, for a key revocation, by public key. Automatic fetches use actor `SYSTEM`
and action `BAN_LIST_FETCH`.

| Resource | Use |
|---|---|
| `GET /v1/ban-lists` | List subscriptions and status |
| `POST /v1/ban-lists` | Add issuer, URL and public key |
| `GET /v1/ban-lists/{issuer}/status` | Read fetch state and signed dates |
| `GET /v1/ban-lists/{issuer}/preview` | Inspect cached entries and their local effect |
| `PATCH /v1/ban-lists/{issuer}` | Rotate the pin |
| `DELETE /v1/ban-lists/{issuer}` | Unsubscribe |
| `GET`, `POST`, `DELETE /v1/ban-lists/{issuer}/exceptions` | List, add or remove local exceptions |
| `POST /v1/ban-list-revocations` | Revoke a public key permanently |

## Official hub publication

Set `OFFICIAL_HUB=true` on the official hub. Set `BAN_LIST_AUTHORITIES` on
the hub and API to the same comma-separated `issuer=publicKey` pairs. The hub
checks its own allowlist. An empty allowlist with official mode enabled
publishes no servers. The default private hub keeps its existing publication
behavior. The `OFFICIAL_SERVER_KEY` credential controls the region badge
independently of this rule.

Set `OFFICIAL_DELETION_POLICIES` to comma-separated
`host:port=https://operator.example/delete` entries on the hub. Use
`:7770=https://operator.example/delete` when the region inherits the hub host.
The publisher should verify the page describes retention and how to request
deletion before adding the exact endpoint. A missing entry, non-HTTPS URL
or embedded credential excludes that region. Remove the entry and reload the
hub configuration to withdraw publication.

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
