# OpenRAC multiplayer Server integration

## Native integration and panel API, 21 December 2026

The current round started at `d291b2d` on `feat/mp-server-integ`. All changes
are local to Server. The fixed native tree and website are unchanged. This
section supersedes the original integration notes below, particularly the
packet assignments, outstanding client work and HTTP route count.

### Deployment and behaviour

- Upgrade the hub, API and regions together. The native client uses TCP
  RESULTS **25**, EXT_RESULTS **16**, EXT_FILTERS **32**, HELLO flags
  **254**, discovery mask **48** and game mask **1087**. Internal ADMIN
  moved to **26**. The old integrated service ids are incompatible.
  The region caps listings at 32 rows, listing text at 128 bytes, adverts
  at 512 bytes and relay frames at 2048 bytes. CREATE2 accepts up to 64
  title bytes. See the [client handoff](CLIENT_HANDOFF.md) for layouts.
- The host's accepted reliable channel 5 match-end broadcast (0x82),
  accepted FINAL, map unload reported as STAGING, and closure retire the
  ballot. A repeated STARTED cannot revive it. LOADING 0 also occurs during
  normal play. A fresh match creates a fresh ballot.
- Missing replies have no vote, including the host's. Ties can end the
  match. Only an outvoted response receives GAME_DATA or contributes to
  integrity failures and review flags. Live and historical rounds retain
  MISSING and TIE. An incomplete match summary is UNKNOWN unless there was
  a MISMATCH. This applies to old events and rollups without rewriting them.
- Set `DEBUG_LEVEL=verbose` to see INFO for joins, departures, host changes,
  refusals, applied restrictions, kick source, vote counts and outcomes.
  Operational kick reasons are HOST, HOST_IDLE, HOST_AWAY, MODERATOR,
  PANEL and INTEGRITY_MISMATCH. Free text stays out of these lines.
- Use PARTY KICK or negotiated ACTION KICK. The server recognizes held
  sessions and, with `FAIRPLAY_AFK=true`, two minutes of continuous neutral
  reports on every local seat with recent movement traffic. The host must
  select the target. No timer issues a sanction. Managed regions require
  an audited hub decision and recheck the room, authority and observed
  condition on return. Standalone host decisions use the local log.
- The hub applies `V63__result_receipts.sql` after V62. Give the API SELECT
  on the signed index, receipts and verified rankings. Keep sealed homes
  private to the primary. Internal ADMIN SOCIAL (12) uses that writer.
  MENUS (13) carries public UI descriptions for registrations advertising
  capability 16. Deploy the updated journal reader on replicas before a
  hub-signed recovery veto.

### Panel handoff for this round

The [OpenAPI contract](docs/api/openapi.yaml) has 67 operations. Twelve
routes were added and one request body was extended. Legacy match and
player routes keep their own data. Read minimum roles below as inclusive.
Every read here requires READ. Forward the session as Bearer and send
`X-OpenRAC-Admin: 1` on writes. Successful writes return `{"ok":true}`.
Every write attempts an audit entry including denials. Times are UTC.

Page requests take optional `cursor` and `limit` (1 to 100, default 50).
A page has `items` and, when another page exists, `nextCursor`. Match ids
are lowercase UUIDs. Other ids are positive integers. Pass the last seen
numeric revision unchanged. Reasons are nonblank and at most 512 characters.

| Method | Path | Minimum role | Request | Response |
|---|---|---|---|---|
| GET | `/v1/signed-results` | viewer | Page | SignedResult page, newest end first |
| GET | `/v1/signed-results/{id}` | viewer | Match id, page for receipts | SignedMatch with receipt page and total conflicts |
| GET | `/v1/signed-results/{id}/receipts` | viewer | Match id, page | ResultReceipt page including conflicts |
| GET | `/v1/verified-rankings/{id}` | viewer | Account id | VerifiedRanking |
| GET | `/v1/clans` | viewer | Page | Clan page on the primary |
| GET | `/v1/clans/{id}` | viewer | Clan id | Clan |
| POST | `/v1/clans/{id}/moderate` | admin | Clan id, `{action,revision,reason}` plus `account` only for REMOVE_MEMBER | Ok |
| GET | `/v1/recoveries` | viewer | Page | Recovery page of pending waits and vetoes |
| GET | `/v1/recoveries/{id}` | viewer | Account id | Recovery |
| POST | `/v1/recoveries/{id}/cancel` | owner | Account id, `{revision,reason}` | Ok, vetoes a pending request |
| GET | `/v1/mirrors` | viewer | Page | Mirror page |
| GET | `/v1/servers/{id}/ui` | viewer | Live registration id | ServerMenus |
| POST | `/v1/servers/{id}/notice` | moderator | Live registration id, `{kind,text,action?}` | Ok after region acknowledgement |

**Signed index.** SignedResult contains `id,issuer,endedAt,verified`.
Verification checks canonical bytes, signature, UUID, issuer, end time
and plausibility. On success it adds `complete,game,startedAt,map,mode,winner,players`.
SignedMatch adds `receipts,conflicts` and, when verified,
`schema,signature,rules,individual,limit,reason,blue,red,hosts,roster`.
Hosts have `epoch,client`. Each roster row contains `seat,played,state,score`.
Played time is milliseconds. The seat contains `slot,client,local,team,account,root`
and score contains `kills,deaths,suicides,first,second,third`.

ResultReceipt contains `source,status,issuer,signature,count,firstAt,lastAt`.
Sources are SERVER and PLAYER. Valid submissions produce STORED, DUPLICATE
or CONFLICT. Identical retries increment the same counter. Conflicts count
distinct conflict rows across pages. The original match never changes.
Deleting an indexed match also removes its receipts. VerifiedRanking returns
`account,position,total,points,games,wins,kills,deaths,suicides,partials,playedMs`.
Equal points share a position. The hub rebuilds the ladder using its issuer
trust policy and account bindings.

**Social.** Clan has `id,name,revision,leader,members,noticeRevision,notice`.
Member and leader values are account ids. Use MODERATE_CLANS for CLEAR_NOTICE,
REMOVE_MEMBER or DISBAND. Removal follows the existing succession rule.
Disband checks every member against protected roles. Audit actions are
CLAN_CLEAR_NOTICE, CLAN_REMOVE_MEMBER and CLAN_DISBAND. A change of leadership
also invalidates an outstanding moderation revision.

Recovery has `account,revision,state,method,approvals` and optional
`readyAt,vetoedAt,blockedUntil`. States are WAITING, READY and VETOED.
The primary receives completed quorums. TRUSTEES means three verified
approvals, PASSWORD means zero and UNKNOWN means unavailable metadata
(-1) for older records. No trustee identities, private contact lists,
encrypted data or inbox items cross this interface. Cancellation requires
KEYS, audits CANCEL_RECOVERY and signs the same seven-day veto used by a
device. It cannot install a replacement. Mirror has `id,state,pending,failures`
and optional `lastAttempt,lastSuccess`. The id is a digest of the endpoint.
Queue counts persist. Attempt and success times and consecutive failures
cover this process lifetime. States are UNKNOWN, HEALTHY, PENDING, FAILING
and DISABLED.

**UI.** ServerMenus contains `server,state,items,truncated`. The state is
AVAILABLE or UNSUPPORTED. Up to 16 items per registration carry
`family,source,validation,revision` and a public `description` only if VALID.
An INVALID file can coexist with a BUILTIN fallback. The other source is
FILE. A registration publishes once. Render all returned labels as text.

NOTICE accepts INFO, WARNING or MAINTENANCE and 1 to 256 Unicode scalars of
plain text. Optional actions match `^server:[a-z0-9_]{1,24}$`. The prior
`{message}` body remains accepted separately as INFO. Audit records the
kind and action. The fixed client receives text in UTF-8 chunks of at most
256 bytes. The optional structured trailer requires game EXT_NOTICES 64
and OFFER_NOTICES 8. Only explicit player selection invokes the callback.

**Error handling.** The existing error envelope applies. A stale home
revision returns 409 STALE_REVISION. Refresh the entity before retrying.
Other relevant codes include 422 INVALID_INPUT, 403 FORBIDDEN,
403 ADMIN_HEADER_REQUIRED, 404 NOT_FOUND, 409 UNAVAILABLE and 409
ACTIONS_DISABLED. An ACTION_TIMEOUT leaves delivery uncertain. Check the
target before retrying. The social writers are scoped to the primary and
not to an individual game region. Notices require action consent on that
specific registration. UI reads do not require action consent.

### Build, startup and verification

Use Java 25 and the Gradle 9.8.2 wrapper. Set `TEST_DATABASE_URL` to an
empty disposable PostgreSQL JDBC database, and supply `TEST_DATABASE_USER`
and `TEST_DATABASE_PASSWORD` privately. The full run used cached dependencies.

```sh
./gradlew --offline --no-build-cache --max-workers=3 --no-daemon clean build --continue \
  :hub:buildHubJar :api:buildApiJar :server:buildServerJar
```

Omit `--offline` on first download. For the combined service set the runtime
`DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` and a private persistent
`TLS_DIRECTORY` as in [administration](docs/admin.md). From the clone root run

```sh
HOST=127.0.0.1 MODE=all DEBUG_LEVEL=verbose java -jar services/server/build/libs/openrac-server-1.0.0.jar
```

Grant the first owner on the host with `./scripts/admin.sh grant account-name owner`
for an existing account. The API defaults to HTTPS on 127.0.0.1 port 7180.
Use the separate API jar with `MODE=api` and the hub's ADMIN_KEYS when
deploying services independently. See [configuration](docs/configuration.md).

The single full build passed all 419 tests in 91 seconds. Subsequent review
found an old match summary that counted every non-pass as FAILED. After
fixing that and filtering legacy evidence and totals, the API suite passed
all 40 tests including the new regression. The API and combined jars were
rebuilt. The final module reports cover 420 distinct tests.

| Module | Passing | Failures | Errors | Skips |
|---|---:|---:|---:|---:|
| api | 40 | 0 | 0 | 0 |
| common | 53 | 0 | 0 | 0 |
| hub | 67 | 0 | 0 | 0 |
| server | 260 | 0 | 0 | 0 |

- Sixteen tests used embedded PostgreSQL 19.0 through PGlite 0.6.3 over
  loopback, including upgrade, restart, receipt deletion and audit checks.
  The disposable socket used `prepareThreshold=0` and
  `FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false` to accommodate serialized
  sessions. The full build used Kotlin's in-process fallback. macOS file
  watching was unavailable. Shadow reported duplicate dependency metadata.
- Packaged all-mode TLS 1.3 checks pinned generated certificates and used
  disposable credentials. API, DB and hub health were UP. Verified all 16
  migrations in order and 10 audit entries. On the rebuilt jars the probe
  initially read the empty server list before the first dashboard poll.
  Waiting for registration resolved it. The final run validated 29 HTTP
  responses against OpenAPI, with 28 successes and one expected 403 for
  an omitted mutation header. Covered owner grant, setup and subsequent
  TOTP login, logout, live and moderation views, new listings, analytics,
  UI inspection and structured notice delivery.
- Native TLS probes used HELLO 254 with 48 and 1087. The hub sent
  RESULTS INDEX schema 1, applied public identity fixtures and resolved
  home lookup. The game's UI DESCRIPTION had schema 1, positive revision
  and the same public JSON as HTTPS. A second connection negotiated 1151
  and got the structured trailer. The fixed mask got only text.
  Both the disposable services and database were stopped.
- Compared 146 packet, opcode, operation, channel and relay entries and
  31 shared constants directly with the native sources. Checked the
  OpenAPI document for duplicate keys, schema validity and distinct
  operation ids. Repository conventions, Markdown links and whitespace
  checks passed.

### Limits and remaining coordination

The signed HTTP views cover the hub index in PostgreSQL or in co-located
memory. Separate memory processes cannot share a signed index. V63 records
eligible hub deliveries from installation onward. There is no backfill,
rejected payload archive or per-device game outbox view. The fixed client
still needs a trusted-only creation control and optional structured notice
UI. It already selects JOIN2 route 2 for a matching inbox code. Confirm
launcher endpoint selection and reviewed locked destinations with the
client lane. No new idle opcode or automatic penalty is required.

The probes used loopback protocol clients. Physical disc matches, the
two-region Linux deployment, independent replica failover, concurrent
native PostgreSQL and panel screenshots remain for the lead.

<details>
<summary>Historical integration report at d291b2d, superseded by the round above</summary>

Branch `feat/mp-server-integ` starts at `origin/feat/admin-api` (`0be958f`, #8).
All six requested tips are ancestors through two-parent merges in the requested
order. The branch is local. No commits were rewritten or pushed.

The clean build passed 406 tests with zero failures, errors or skips.
All 15 migrations applied on a fresh embedded PostgreSQL 18.7 database. The V4
upgrade and second startup passed. The combined TLS smoke run passed on the
rebuilt service jars. Coordinate the packet changes below with both native clients.

## Merges and decisions

| PR | Remote branch under `origin/feat/` | Tip | Merge | Resolution |
|---|---|---|---|---|
| #9 | `signed-results` | `ba7c8c5` | `8d98f6f` | Kept admin traffic and result delivery on independent packet IDs and both sets of lifecycle hooks. |
| #10 | `c12-ban-lists` | `6711955` | `4d81f64` | Preserved the API reveal parameter alongside the issuer parameter. |
| #11 | `c9-moderation` | `9ecd5a5` | `7cf07a1` | Scoped policies, command authorization and evidence coexist with signed results and list enforcement. |
| #12 | `c10-fair-play` | `5712d36` | `ec10603` | Preserved both evidence types, negotiated capabilities and role checks. |
| #13 | `c11-social` | `a4ae8dd` | `a1cee33` | Clean merge. Added invitation validation and PostgreSQL restart coverage afterwards. |
| #14 | `c14-ui-descriptions` | `a925666` | `146d60f` | Clean merge. Verified a native description over TLS. |

### #9

- `docs/protocol.md`, common `Packets.java` and `Opcodes.java`. Kept #8's
  TCP `ADMIN` at 25. Moved #9's `RESULTS` from 25 to 26 and its HELLO
  `EXT_RESULTS` from 16 to 32 because #11 needs 16 for `EXT_FILTERS`.
  `EXT_FAIRPLAY` remains 1024. With client flags 254 the combined extension
  masks are 48 for initial discovery and 1087 on a fully enabled game link.
  The individual features remain optional. The next free TCP packet is 27.
  Clients built against #9 alone must update both numbers. `30ce12d` pins them
  in a common codec test and corrects the protocol and stats tables.
- Hub `IncomingHelloPacket`, `IncomingRegisterPacket` and game `IncomingHubPacket`.
  Send the announcement and negotiated result index. Read and write the listing
  ID, negotiated admin u32 mask and optional u8 result schema 1 in that order.
  Legacy registrations can omit extensions.
- Game `Server`, `PacketRouter` and the hub and game `PacketRouterTests`.
  Start and close the API and the result outbox, and route and check both
  packet families on their respective connections.
- Game `Party`, `PartyController` and `Rac3Relay`. Track signed participation
  alongside live telemetry. Finalize once across staging, close and host loss,
  record ejections as `KICKED`, and retain integrity reporting, map and mode
  accessors, rules, limits and wide score observations.

### #10 and #11

- `docs/api/openapi.yaml`. Resolved #10's component conflict by keeping both
  `Reveal` and `BanListIssuer`. Preserved each ban-list, server role, report and
  appeal operation when #11 inserted paths at the same location.
- `docs/protocol.md`. Combined signed results, extended room and channel
  admission, moderation receipts, `GAME_RESULT` and publication acknowledgements.
- API `Router` and `Storage`. Kept catalog dispatch, transaction and actor
  context for live commands, and policy refresh after committed changes to
  lists, grants, sanctions and appeals. Redact IP, prefix and device ban values
  unless explicitly revealed with permission. Preserve registration host
  handling. Load the V30 memory schema before V40.
- Hub `AdminController` and `Policies`. Combine subscribed account bans with
  local sanctions. Filter grants and scoped sanctions per authenticated
  registration. Preserve list eligibility, expiration and the current-policy
  acknowledgement required for official publication.
- Game `Party` and `PartyController`. Preserve creator rights, card and room
  restrictions alongside match tracking. Use one managed kick path, with the
  same ejection, telemetry and result accounting for a removed seat.

### #12

- `docs/api/openapi.yaml` and `docs/protocol.md`. Retained both `FlagId` and
  `BanListIssuer`, the verified stats path, optional integrity observations and
  all negotiated masks. API `Storage` applies V50 after V30 and V40.
  `ApiTests` keeps both the scoped and fair-play test groups.
- Common `NetworkConstants`, game `IncomingHelloPacket` and `Party`. Preserve
  independent filters and observations, including the eligible ping, filter and
  observation bits on non-key links. Keep identity-based kick tracking and
  emit a single event. Common `Admin.Event` explicitly uses
  `com.openrac.fairplay.Evidence` so the nested `Admin.Evidence` continues to
  represent recipient-bound chat receipts.

## Database and audit

The hub owns `services/hub/src/main/resources/db/migration/`. Flyway ran these
files in numeric order. No versions collided. No existing file was renumbered
or had its checksum changed for the integration.

| Version | File | Source |
|---|---|---|
| 1 | `V1__accounts_and_sessions.sql` | master |
| 2 | `V2__stats_ladder_and_history.sql` | master |
| 3 | `V3__shared_rac3_family.sql` | master |
| 4 | `V4__player_keys.sql` | master `0754875` |
| 5 | `V5__administration.sql` | #8 |
| 6 | `V6__protect_audit.sql` | #8 |
| 7 | `V7__telemetry_cursor.sql` | #8 |
| 20 | `V20__signed_results.sql` | #9 |
| 30 | `V30__server_moderation.sql` | #11 |
| 31 | `V31__audit_retention.sql` | #11 |
| 40 | `V40__ban_list_subscriptions.sql` | #10 |
| 50 | `V50__fair_play.sql` | #12 |
| 60 | `V60__social_homes.sql` | #13 |
| 61 | `V61__permanent_admin_audit.sql` | Integration `87ecaa6` |
| 62 | `V62__fair_play_result_reference.sql` | Integration `e100b49` |

V31 allowed deleting audit rows older than a year. V61 restores the statement
guard on DELETE alongside UPDATE and TRUNCATE. The API no longer sweeps
`admin_audit`. Player reports still expire after 90 days and game-action
deduplication records after 365 days. V62 adds nullable UUID
`telemetry_events.result_id` for late delivery and account deletion.

The panel uses the existing session principal and `Role.Permission` checks.
Server roles apply only to their registration scope. The hub supplies that
scope and the API rechecks rank and protected targets. An in-game grant never
confers a panel login. The router audits successful writes in their transaction,
records rejected mutations and audits personal data releases. Managed in-game
actions use request IDs and the same operator audit. A standalone server
without an authenticated administration link retains local host kick logging.

## Implemented handoffs

- **Fair play to room policy** (`d32e451`). No universal score cutoff was
  specified. `TRUSTED_MIN_SCORE=0` disables trusted rooms by default. Choose
  1 through 100 on an official region with admin actions to enable them. The
  region negotiates `TRUST_SCORES` (8). The API sends the review score for
  currently connected accounts on that hub boot and registration via
  `Admin.Action.TRUST` at most every five seconds. Scores expire in 30 seconds.
  `CREATE2` flag `LIST_TRUSTED` (16) gates creation, visibility, direct joins,
  finding, invitations, confirmation and resume. Missing, stale or guest scores
  fail closed. No automatic kick or ban follows a score change.
- **Social invitations to JOIN2** (`d32e451`). Both sides use the common
  six-character room code validator. The signed social `join` action encodes
  the destination as lowercase hexadecimal ASCII. Decode it to an endpoint
  alone for a lobby or `host:port CODE` for a room. The client connects and sends
  `JOIN2` route 2 with just the code and the current listing revision, or zero
  when unknown. The server enforces normal identity, allow list, password,
  trust, capacity, reservation and kick checks. Inbox expiry after ten minutes
  cannot revoke knowledge of a public code. See [Social homes](docs/SOCIAL_HOMES.md).
- **Signed results to evidence** (`e100b49`). Official observations carry the
  match UUID. Evidence reads check the indexed envelope's signature, exact UUID,
  time, account and available map, mode and seat. Late results can appear on a
  subsequent read. Guests, untracked matches, missing or deleted envelopes and
  a separate memory-only API have no linked result. Signed participation does
  not decide a review or change sanctions. Verified ranks stay separate from
  the legacy ladder.

## Panel handoff

[OpenAPI 3.0.3](docs/api/openapi.yaml) validated with duplicate-key rejection.
The union contains all 37 base operations and 18 additions, each once.
The contract shares the error, cursor, limit, mutation header and `PanelRole`
components. Derive controls from `GET /v1/auth/me` permissions. Forward
`X-OpenRAC-Admin: 1` for writes, including DELETE bodies. Keep session
handling and CSRF protection server-side.

| Method | Path | Panel work and permission |
|---|---|---|
| GET | `/v1/ban-lists` | List issuers, freshness and eligibility with `READ`. Only owners see the URL. |
| POST | `/v1/ban-lists` | Subscribe with issuer, URL, public key and reason. Requires `SETTINGS`. |
| PATCH, DELETE | `/v1/ban-lists/{issuer}` | Rotate a public key or remove a subscription. Require `SETTINGS` and a reason. |
| GET | `/v1/ban-lists/{issuer}/status` | Show latest fetch, serial and retained status with `READ`. |
| GET | `/v1/ban-lists/{issuer}/preview` | Preview retained entries with `READ`. |
| GET, POST, DELETE | `/v1/ban-lists/{issuer}/exceptions` | Read with `READ`. Add or remove an account root with `SETTINGS` and a reason. |
| POST | `/v1/ban-list-revocations` | Revoke an authority by public key with `SETTINGS` and a reason. Handle 409 `BAN_LIST_CONFLICT` on conflicting edits. |
| GET, POST | `/v1/server-roles` | Owner-only `MANAGE_ADMINS`. Send `scope`, `account`, `role` as `owner`, `admin` or `player` to clear. Rows use `OWNER` and `ADMIN`. |
| GET | `/v1/reports` | Show recipient evidence under `PERSONAL_DATA`. Opening this list records `REVEAL`. |
| GET, POST | `/v1/appeals` | `BAN` reads and transcribes `ban,message`. Decisions require `BAN_PERMANENT` and `id,accept,reason`. Acceptance revokes the ban. |
| GET | `/v1/fairplay/flags` | Filter by `source`, `server`, `from` with `READ`. Use the retained event ID for detail. |
| GET | `/v1/fairplay/flags/{id}/evidence` | Show samples, provenance, score, trust and optional signed participation with `READ`. |
| POST | `/v1/fairplay/flags/{id}/review` | `FAIRPLAY_REVIEW` for admins and owners. Only pending `PLAYER_CLAIM` rows where the reviewer is neither party. Send a reason and `CONFIRMED`, `FALSE` or `INCONCLUSIVE` as `verdict`. Refresh on 409 `REVIEWED`. |

Existing views also need the following changes.

- `GET /v1/servers` and `GET /v1/servers/{id}` provide `scope` and
  `capabilities`. Distinguish admin actions (2), in-game moderation (4) and
  trusted score support (8). Keep the registration's `region/name/port`
  combination unique and stable because it determines the role scope.
- `GET /v1/bans` returns `scope` (empty for hub-wide bans).
  `POST /v1/bans` creates hub-wide bans. Its targets include `device`
  (`PERSONAL_DATA`) and `ip_prefix` (`MANAGE_ADMINS`). IP, prefix and
  device values remain masked without authorized `reveal=true`.
  `DELETE /v1/bans/{id}` takes a reason. Keep the seven-day moderator limit.
- `GET /v1/fairplay/events` remains available. Link to the matching flag ID
  where retained. The new optional `signedResult` on evidence contains
  `id`, `complete`, `participation`, `playedMs`, `slot`, `kills`, `deaths`
  and UTC `endedAt`. Participation is `PRESENT`, `LEFT`, `KICKED` or `AWAY`.
- #9, #13 and #14 use native protocol operations. They add no separate HTTP
  routes. No panel files changed in this clone.

## Reproduction and verification

Use Java 25 and the Gradle 9.8.2 wrapper. Point `TEST_DATABASE_URL` at an
empty disposable PostgreSQL database via JDBC. Supply `TEST_DATABASE_USER`
and `TEST_DATABASE_PASSWORD` privately. The tests create and clean schemas.
With cached dependencies the final macOS command was

```sh
export JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=/tmp
./gradlew --offline --no-build-cache --max-workers=3 clean build --continue \
  :hub:buildHubJar :api:buildApiJar :server:buildServerJar
```

Omit `--offline` on a first download. Native macOS `initdb` could not allocate
shared memory under the sandbox. The escalation request failed. Tests and both
smoke runs used disposable embedded PostgreSQL 18.7 via PGlite on loopback
with `prepareThreshold=0` and `FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false`.
The embedded socket serializes sessions. The session lock avoids a waiting
transaction blocking Flyway's migration connection. Normal PostgreSQL retains
Flyway's default. Native concurrency and Linux deployment remain to be tested.

| Module | Tests | Failures | Errors | Skips |
|---|---:|---:|---:|---:|
| api | 37 | 0 | 0 | 0 |
| common | 52 | 0 | 0 | 0 |
| hub | 65 | 0 | 0 | 0 |
| server | 252 | 0 | 0 | 0 |
| **Total** | **406** | **0** | **0** | **0** |

- 16 tests used PostgreSQL, including 14 hub tests, API persistence and
  ban-list restart. The V4 fixture retained its existing account and player
  key, passed Flyway validation, applied zero changes on restart and rejected
  audit deletion. A V2 upgrade and sealed social restart were also exercised.
- Each merge compiled through `testClasses`. Resolved duplicate MVStore
  packaging by using a single H2 dependency. The initial embedded run stalled
  on the transaction lock. The first completed suite reported three failures
  among 405 tests. Corrected the old ban insert, consumed the sender's chat
  receipt in the TLS test and distinguished journal rejection from sealed
  data decryption errors. All 22 tests in the affected suites passed on rerun.
  The clean build above includes the additional wire regression.
- Verified role denials and audit records, scoped kick handling, trusted hidden
  room creation and invitation confirmation over TLS, and evidence that appears
  after signed delivery and disappears after deletion.
- Checked the OpenAPI document with `openapi-spec-validator`. All 55 operation
  IDs are unique. Compared method and path pairs to the branch tips and the
  panel table above. The convention check reported zero findings across
  334 files including this report. Link checks found no broken links in
  20 repository documents or this report. The following checks passed.

```sh
python3 scripts/check_conventions.py --all --commits origin/master..HEAD
python3 scripts/check_links.py
python3 scripts/check_links.py REPORT.md
git diff --check origin/feat/admin-api..HEAD
```

### Launch and smoke checks

Use the same private `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`
and persistent TLS directory for the local deployment and host CLI. See
[administration](docs/admin.md) and [database setup](docs/database.md).
Start the stack and run the grant in another terminal for an existing account.

```sh
./scripts/run_server.sh --mode all
./scripts/admin.sh grant account-name owner
```

The local run used loopback ports, generated credentials and trusted the
generated TLS certificates. A disposable bcrypt account received the host CLI
grant. All 21 HTTPS requests returned 200 and matched their response schemas.
Health showed API, DB and hub up. Login, TOTP setup, `auth/me`, logout and
a subsequent login with a new TOTP passed. Checked overview, registration
list and detail, catalog, ban lists, roles, reports, appeals, flags, events,
audit and version. Confirmed audit entries and the ordered Flyway history.

Native TLS probes received #9 `RESULTS INDEX` schema 1 from the hub, applied
public identity fixtures and resolved #13 `ACCOUNT IDENTITY home:lookup`,
and fetched #14 `UI DESCRIPTION` schema 1 with a positive revision from the
game server. All services and test databases were stopped after verification.

## Coordination listed at d291b2d

- Align native packet numbers, extension masks and trusted-room UI. Route the
  signed social inbox location into `JOIN2` in the client. Allow reviewed locked
  destinations to reach `CHANNEL2` in the launcher while retaining policy checks.
- The lead still needs the two-region Linux run, real PAL and NTSC-U match
  completion, delivery and verified ranks, UI interaction and panel screenshots.
  Validate live vehicle and weapon traces, mobile recovery cost, mirror outage
  and recovery with separately deployed authorities, and proxy log settings.
- Safe live resume on the native client, host-controlled idle removal, host
  departure penalties and clan scoring remain separate client or policy work.
  No new automatic penalties were introduced.

</details>
