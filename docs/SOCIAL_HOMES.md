# Social homes and account recovery

## Installation

The account hub is the sole writer for a root public key in its namespace. Run
one such hub against the database. Flyway V60 adds `social_home`. The in-memory
store is for tests. Stopping an in-memory hub loses its directory and homes.
Back up the database and protect the hub identity separately. The sealed rows
need the same Ed25519 signing identity after restart. The public name archive
alone cannot restore friends, blocks, backups or lists.

A hub works as a single home without configuration. For replication, use the
following environment variables. Comma-separated lists contain no whitespace.
Use canonical DNS names or IPs with explicit ports.

| Service | Setting | Example |
| --- | --- | --- |
| Any home | `HOME_MAX_PLAYERS` | 100000 by default, zero stops new allocations |
| Any home | `HOME_LOCAL_ONLY` | false by default. True requires a live local directory root for incoming mirrors and redirects |
| Primary | `HOME_ADDRESS` | `account.example.org:7177` |
| Primary | `HOME_MIRRORS` | `east.example.org:7177,west.example.org:7177` |
| Each secondary | `HOME_ADDRESS` | Its own entry from the primary list |
| Each secondary | `HOME_AUTHORITIES` | Comma-separated raw Ed25519 public keys of allowed primary hubs, 64 lowercase hex digits each |

The operator controls all outbound destinations. Replication requires TLS 1.3
and a certificate trusted by the primary JVM for the mirror hostname. For a
private installation provision the mirror certificate in the JVM trust store.
Validate the identity and certificate with the mirror operator first.

Deploy the updated identity log reader to game servers and subscribers before
enabling weak recovery. Older clients can still use the account service.
Older readers of the public journal cannot validate the two new events.

## Request budgets

Every rolling minute allows 30 social writes per root and 120 per source
IPv4 address or IPv6 /64. The home charges verified commands across devices,
connections and website writes. The authenticated API supplies the transport
address in the unused value field of social writes. Older APIs share a
fallback address. Invitation sends also retain their five-second interval.
Reads keep their existing limits. A lookup or mirror copy that returns an
encrypted recovery backup has a separate budget of 5 per root and 20 per
network per minute. A full budget returns `quota`.

## Ordering, migration and outages

The write quorum is **one specific primary**. Mirrors have no votes. The
primary serializes account and social changes, orders recovery by its clock,
and verifies trusted devices against the live directory. Keep that clock
synchronized. The client clock cannot make a wait finish earlier. If the
primary is offline, writes, recovery decisions and authorizations wait.
Never promote an isolated mirror or merge decisions by wall time.

A device signs the next account-specific social revision. Invitations, changes
to a pair and clan membership update all affected rows in one transaction.
Conflicting writers get `stale`. Refresh, inspect the winning state and reapply
the edit. Deletion and clear leave signed version floors. The identity journal
commits before the home transaction. On startup the hub checks for missed
identity changes and reconciles them from the verified journal.

The player saves a signed profile listing the primary and up to two allowed
secondaries. To replace a secondary, allow both endpoints, save the new list
and keep the old endpoint reachable and allowed until the pending count clears.
Each change queues the latest signed image for every current mirror. Old
destinations receive a targeted removal record. A removed endpoint may hold
an earlier encrypted copy until it acknowledges deletion. The outbox survives
restart. The sweeper retries up to 16 accounts per pass every 30 seconds.
Updates may coalesce, so a mirror that missed a pending request can receive
its authoritative cancellation or completion directly.

Each secondary stores the highest signed revision for the authority and
account. It accepts an identical retry, rejects different data at the same
revision, and rejects lower social or identity revisions. A conflicting
secondary stays pending until reconciled by a newer primary revision. A
launcher may retrieve missing ciphertext from a mirror only when its hash,
signature, recipient, identity and version match the current primary view.
A server operator moving an existing namespace must preserve the hub identity,
database and journal. A player can instead switch to another authority.

## A player moves to an independent home

The launcher reads its own sealed copy. A recovery-key signature binds
`openrac-route-v1|root|version|hub|device|address`. The new hub requires
a live device for that root, an increasing revision, its own hub key, the
configured endpoint if present and no pending recovery. The launcher publishes
a new signed profile and encrypted lists there. It restores each portable
pair with both signed decisions and their original delegations. This updates
the moving player's contacts only. Imported contacts cannot vote in recovery.
The new authority owns its name directory, clans and recovery policies.

A relay accepts a public route with the root's signed registration work,
retains the highest version and rejects conflicting repeats. A signed
`visit` returns public routes and friend-only activity. The owner must
still list the visitor and not block them. A visitor unknown to the local
directory must hold the original device key in the pair. Explicitly choosing
another home for discovery shares the queried public keys with that home.

## Launcher negotiation

The existing ACCOUNT identity operation carries `home:` requests. The
`home:lookup` response adds an optional `features` mask, zero if absent.

| Mask | Use |
| --- | --- |
| 1 | Signed `details`, `proof` and `pulse` for requests, verified pairs, devices, clan tags and presence |
| 2 | Signed `rank` reads and `receipt` ingestion when the verified result index is available |
| 4 | Signed `pair` and `visit`, paper-signed `move` and relay `publish` |

`home:features` reports relocation support, the destination key and time
before registration. Extra data travels separately from the old view so a
pair of delegation chains fits in one bounded reply. The full profile limit is 4096 UTF-8 bytes across the signed profile,
signed encrypted list (including base64, nonce, tag and signature) and
recovery backup. Friend, clan and inbox records have separate limits.
Primary and mirror writes both check the total. Player quotas count a root
once across local rows, mirrors, redirects and retained deletion records.
Reducing the limit keeps existing records and prevents new allocations. The launcher accepts
plain JSON or a bounded zlib stream after decryption and limits expansion to
65,536 bytes.

## Privacy and limits

* Social and routing rows are sealed with AES-GCM, a random nonce and the
  row key as associated data. Only the primary uses the routing metadata
  in memory to validate invitations, membership, blocks and trustee age.
  The portable list ciphertext has a separate player-held key. Mirrors
  receive the profile, encrypted lists, restricted backup and recovery
  decision. They receive no unencrypted contact list or inbox.
* Each account has at most 32 friends, 64 blocked keys, 16 inbox items
  and 16 outgoing clan invitations. A clan has up to 16 members. Allow
  five seconds between sends and one pending item of each kind per sender.
  Friend and clan invitations last at most a week. Direct game invitations
  last at most ten minutes and require an accepted pair. The signed `join`
  payload encodes an endpoint and optionally a space and a six-character
  region code, for example `play.example.org:7770 ABC234`. The name of the
  online game can follow (`play.example.org:7770 ABC234 rac4`). Without it an
  invitation with a code is for Up Your Arsenal. An endpoint alone
  opens the lobby. For a room, the client connects to that endpoint and sends
  [JOIN2 route 2](protocol.md#room-policy-and-moderation) with just the code
  and revision zero unless it has a current listing. The invitation carries
  no password and grants no exception to room policy. Expiry removes the
  inbox item. It cannot revoke knowledge of a public join code.
* Presence defaults to invisible. Visible clients renew one lease per
  minute. The lease expires after 120 seconds and is shown only to accepted
  friends. A visible game can include its stage, endpoint, joinability and
  visible platform and input, and the online game (`rac3` or `rac4`) as an
  eighth field of the pulse, which older launchers leave out. A hidden card omits both enums and its label.
  A normal poll renews online status while preserving any current activity.
  Only a fresh pulse extends the lifetime of the address and join flag.
  Going invisible clears last seen. Room codes stay in invitations.
  Normal connection logs still identify TCP peers.
* A restricted password signer or three separate preselected friends out of
  five can authorize a new device. The primary checks the 30-day friendship
  age at configuration and authorization. Removing a trustee clears the
  group. One pending replacement waits 72 hours. A current device or the
  paper key may veto until completion. A veto locks both methods for seven
  days. Paper recovery also vetoes an outstanding request.
* Completion requires the candidate to sign again. It replaces all devices,
  clears both weak recovery methods and hides the account. Strong paper
  recovery remains available. The account key and list key are independent.
  Losing every copy of the list key can permanently lose encrypted history.
