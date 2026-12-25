# Results and rankings of the online games

Up Your Arsenal uses `rac3-60-1` and Deadlocked `rac4-60-1`, PAL and NTSC-U alike. Each has a ladder
of its own under the policy below. What Deadlocked's results have of their own, and the rules its
matches end by, is in [deadlocked.md](deadlocked.md#results). The hub indexes signed matches from trusted
game servers. A direct or catalog login reads that server's local standings.
[Packet 25](protocol.md#signed-rac3-results) defines the exact bytes, version
negotiation, receipts and Medius layout. A signature identifies the issuing
server and protects the report against alteration. Gameplay still runs on a
player's console. A dishonest host can send false scores on both paths.

## Running the index

- Set `RESULT_FILE` on each game server to a private writable MVStore path
  (default `data/results.mv`). Each process needs its own path. Keep the
  server's existing Ed25519 identity stable across restarts.
- On a separate hub, set `RESULT_ISSUERS` to a comma-separated list of
  lowercase 64-hex **public** server keys. The empty default trusts no
  remote issuer. Registration, name-directory membership and player uploads
  never grant issuer trust. In `ALL` mode an empty list defaults to the
  co-located issuer. An explicit list replaces that default, so include
  that issuer or its historical windows when configuring other servers.
- For key rotation use `key@fromMillis@untilMillis` for each interval. The
  whole match must fall in one interval, including its start and excluding
  the upper bound. A bare key has no expiry. Preserve historical windows
  for old matches and offline retries. Remove a compromised key and restart
  the hub to exclude its matches from the rebuilt standings. An issuer's
  claimed match time cannot prove when a compromised key signed it.
- Use PostgreSQL for durable hub history. Flyway migration V20 creates
  `signed_results`, `verified_rankings`, `result_tombstones` and
  `result_deletions`, and V72 gives the rankings their game. The hub supports one writer. With no database the hub
  keeps the same projection in memory for the process lifetime. Acknowledged
  history on an in-memory hub does not survive restart.
- For read access use `Ingest.current().results()`, `rank`, `position` or
  `page`. The game server exposes `ResultOutbox.current().store()` with
  `result(UUID)` and the same ranking reads. Services are absent until
  startup. The game server follows the existing pinned name feed for
  account identities, current displays and deletions.

## Evidence and conflict policy

On a new STARTED transition the game server generates a random UUID and
freezes the accepted settings, map, mode, rules, console, player slot, team
and authenticated account bindings. It requires two consoles, a complete
starting roster and a capable host. Only the primary local player of a proven
account can rank. Guests, unclaimed identities and additional split-screen
players have zero account and public root. Late arrivals cannot inherit a
starting player's score. The server measures attendance with its monotonic
clock from load completion or an accepted integrity reply, excluding away
time. Wall time anchors the start and elapsed time determines the end.

A report must name this match and the current host generation, advance its
sequence, fit the room width and preserve each present player's seat and team.
Kills, deaths and suicides must be cumulative. Each counter is limited to
10 plus five per played second, capped at 32767, and suicides cannot exceed
deaths. The index rejects duplicate identities, invalid slots, implausible
duration (over six hours), ends over 60 seconds in the future and inconsistent
winning sides. The server also checks every final against the actual accepted
reliable channel 5 broadcast, including the wide-room companion.

- On host change the id and seats stay fixed. The new host receives a fresh
  sequence in the next party epoch. The old host cannot submit another final.
  A successor outside the original roster can only leave a partial result.
- Leave, disconnect and kick stop the affected player's clock and freeze the
  last accepted checkpoint for that seat. A replacement cannot score for
  it. A resumed session continues its clock. Only explicit leave by a host
  incurs the penalty below. A kick or a network loss incurs none.
- The first corroborated, plausible final closes the match exactly once.
  Differing broadcasts or a mismatched final before closure disqualify the
  finish. Returning to staging, losing the party or ending on integrity
  failure preserves a checkpoint as a partial with no winner. Without a
  checkpoint or accepted final there is no signed record.
- In Up Your Arsenal reasons 1 and 5 use the retail timeout comparison. Deathmatch compares
  kills minus suicides, then fewer deaths, by present side. Capture the flag
  compares captures. A tie or siege timeout is a draw. Reasons 2, 3 and 4
  require the corresponding frag target, siege victory or capture target.
- The hub verifies the schema, issuer window, signature, plausibility, name
  directory bindings and tombstones on upload. A player must be on that
  roster. Byte-identical repeats for a UUID are acknowledged once per upload
  and counted once. A different valid result for that UUID gets CONFLICT.
  The first committed record stands.

## Ranking policy

Each game is ranked from its own matches alone. Replay in ascending end time, then Java UUID order. A late upload triggers
a sorted rebuild. The hub also rechecks signatures and policy on rebuild.
Each account with at least ten seconds of play contributes its measured time
and recorded kills, deaths and suicides. It earns a completed game only on a
final where it was present for at least 30 seconds and at least half the
server interval, with at least one opposing account meeting those conditions.
All other counted appearances add one partial and earn no win or points.

A win, draw or loss starts at 100, 40 or 10 points. For each eligible opposing
account the day's first meeting weighs 100% and later meetings 25%.
The daily count spans modes, including on single-mode boards.
From the third meeting on that opponent awards no win. A key less than
seven days old at match end halves both contributions. Average across
eligible opponents, round points down and carry fractional wins until
they add up to a whole win. Hub and region store the young slots on
first acceptance. Unknown registration times get no age discount. Results
already stored without a mask keep the original 100/25/0 points and wins. The day changes at UTC
midnight by match end. Only eligible completed meetings use up a weight.
Explicit departure by any player who hosted costs 10 points once per counted
match, floored at zero. A kicked or away player cannot earn finish points.
Sort by the requested column, then account id. Equal values share a position
and the next position skips the tied rows.

## Delivery and deletion

The game server commits the exact signed bytes, rank changes and per-recipient
outbox together before sending. Destination zero is the hub. Each participating
account has its own durable copy. Guests can receive a live copy only.
Reconnect resumes pending delivery. Every 15 seconds the worker advances
through up to four pending deliveries per connected destination. Only a
matching receipt on that destination's channel retires the entry. The hub
commits its UUID and ranking changes together before acknowledging. Duplicate
receipts also clear pending entries. DELETED and CONFLICT are terminal on the
hub link. Unknown issuers and unresolved account bindings can be retried
after configuration or directory changes.

Deletion removes every affected signed envelope, all its pending copies and
its contribution to every player. Editing a row would invalidate the shared
signature. Durable UUID and account-id tombstones block both exact replays
and resubmission under a new UUID. Startup checks the name journal for
deletions missed during shutdown. A remote game server must receive the
directory update before it can purge its own store. Private files already
delivered to participants cannot be recalled. A deleted result cannot be
restored to the index from one of those files.

## Legacy data

Old `HUB RESULT` scoreboards, client-written ladders and career uploads stay
in their historical stores. No legacy value enters verified rankings.
A player using an older peer still has the original STATS protocol.
The launcher seals new 256-byte cosmetic career copies per device. The port
can import a prior hub copy once when the local profile is empty. An unreadable
encrypted copy fails closed. There is no cross-device career synchronization.

## Up Your Arsenal's shared family

PAL and NTSC-U players share the family `rac3-60-1`. When the hub first starts with
`V3__shared_rac3_family.sql`, each account's stats from `rac3-pal-1` and `rac3-ntsc-1` are copied into
it once: totals are added up, and of the ladder rows and career bytes the newest counts, as the hub
does not read them. The old rows stay, for games not updated yet. What such a game writes after that
stays in its old family.
