# Multiplayer administration

The API serves [the v1 contract](api/openapi.yaml) over TLS 1.3. Only the server side of the
panel should connect. Start one API per hub. A poller consumes the hub's event cursor and
maintains the historical tables. The game server is independent of PostgreSQL.

## One machine

Use Java 25 and run from the repository root. Place local settings in the ignored `.env`.
Set `DATABASE_URL`, `DATABASE_USER` and `DATABASE_PASSWORD` for persistent deployments.
Use an access-controlled credential file or the service manager's secret store. Keep credentials
out of command lines and logs.

```sh
./gradlew :api:buildApiJar :server:buildServerJar :hub:buildHubJar
./scripts/run_server.sh --mode all
```

This starts a hub, an opted-in game server and the API on `127.0.0.1:7180`. Registration and
admin traffic use real TLS connections over loopback. The local hub trusts this process's
API identity and verifies a process-local region credential. No public port is needed for
operator access. Use `GET /v1/health` to check the API, DB and hub individually.

## Separate services

1. Start `./scripts/run_hub.sh` first so the hub migrates PostgreSQL. Configure
   `HUB_ADDRESS` on both clients. Use `HUB_TLS_CERT` for the exact public hub leaf on a private
   deployment. A public hub needs a trusted chain and a matching hostname.
2. Run `./scripts/run_server.sh --mode api` or
   `java -jar services/api/build/libs/openrac-api-1.0.0.jar`. The default listener is private.
   Give the API the same database, a separate pool and its own persistent TLS directory.
3. Copy the API's **public** `data/tls/api/identity.pub` to a trusted operator machine. Obtain its
   raw Ed25519 key with the command below. It prints public bytes only.
4. Put this 64-character lower-case hex key in the hub's `ADMIN_KEYS` list and restart the hub.
   The API retries the signed handshake. A missing or incorrect pin leaves the hub status
   `DOWN`. The TLS leaf and logged SHA-256 fingerprints are different values.
5. Start each region in `MODE=region`. Set `ADMIN_ACTIONS=true` on participating regions.
   Give trusted deployments a separate, randomly generated `OFFICIAL_SERVER_KEY` matching the
   hub's setting to display the official flag. Keep that credential private to these machines.
   A region can opt in without being official. Private hubs also list legacy registrations with no
   extension bits. Set `ALLOW_PLAIN=false` once all game clients support TLS.

```sh
tail -c 32 data/tls/api/identity.pub | od -An -tx1 | tr -d ' \n'
```

Back up the API identity along with PostgreSQL. It protects enrolled TOTP seeds. Restore the
same key pair when renewing certificates or moving machines. Pin a replacement before
removing a retired key from `ADMIN_KEYS`. Changing the API identity requires re-enrollment
or a planned migration of sealed seeds. Keep a second owner and tested backups.

## Docker Compose

Set a unique database password in the local deployment settings before the first start.
`docker compose up -d --build` creates separate service data volumes. The API listens on
7180 in its container and publishes only the host's loopback port. Obtain the public key
using the command below, add it to the hub's `ADMIN_KEYS` in the local settings, then run
`docker compose up -d --force-recreate hub`. The region and API reconnect.

```sh
docker compose exec -T api tail -c 32 /app/data/tls/api/identity.pub | od -An -tx1 | tr -d ' \n'
```

Run host management in the hub container with `docker compose exec hub scripts/admin.sh list`
or `docker compose exec hub scripts/admin.sh grant account-name owner`. Use an interactive
terminal for a key-only account. The bundled region opts in by default. Configure database
and TLS permissions separately for production as described in [database.md](database.md).

## First owner and roles

First register an account in the game. From a terminal on the hub host using the same database
settings, grant it a role. Supply an account name or decimal id. A matching name wins on the CLI.

```sh
./scripts/admin.sh grant account-name owner
./scripts/admin.sh list
./scripts/admin.sh revoke account-name
```

The last command works only when another owner remains. Only the host can bootstrap an owner.
Legacy password accounts use the hub bcrypt hash. Current key-based accounts have no such
hash. When granting one, the CLI prompts privately for a separate 12 to 32 character admin
password. This hash lives in `admin_roles` and grants no legacy game login. The web API
returns `HOST_PASSWORD_REQUIRED` when that step is needed. Role changes end existing sessions.
Use account ids in web grants and revocations. The API refuses self-edits and removal of the
last owner.

| Role | Additional access |
|---|---|
| `viewer` | Read operational resources, settings and audit with masked addresses |
| `moderator` | Kick, notice, chat or voice mute, player notes, bans and unbans up to seven days |
| `admin` | Longer and permanent bans, close room, drain, personal data, clan moderation and managing moderators and viewers |
| `owner` | Manage admins and other owners, reset another operator's factor, veto pending recoveries and edit settings |

Player addresses are masked by default. A role with personal-data access receives them only when
the request carries `reveal=true`, and each such response creates a `REVEAL` audit entry. A server
registration's host is not player data and is never audited. The current account schema has no email field.
Keep private information out of announcements, notes, free-text reasons and game names.
Operators with read access can see these texts.

Without PostgreSQL, run the CLI as the same service user on the **API** host while it is
running, with the same `TLS_DIRECTORY`. A private Unix socket under `api/local` connects to
the in-memory store. All mode shares the hub accounts. Separate memory processes receive
only public directory information, so provision the admin password locally. Roles, sessions,
audit and history in this mode are ephemeral. Use PostgreSQL on a live service.

## Signed ban lists

Owners can manage [signed account subscriptions](ban-lists.md) through the
API and CLI. Viewers can inspect freshness and preview the last verified
entries. Official hubs require at least one approved, current subscription
without exceptions and a region policy receipt.

## Login and recovery

Every mutation, including login, requires `X-OpenRAC-Admin: 1`. Send JSON using
`Content-Type: application/json`. The panel must independently verify double-submit CSRF
on its browser routes. Send the username and password to `POST /v1/auth/login`.

- `totp_setup_required` returns `challenge` and `provisioningUri`. Render the URI locally
  without a third-party QR service. Send `challenge` and the six-digit string `code` to
  `POST /v1/auth/totp/setup`. Store the ten returned recovery codes offline immediately.
- `totp_required` returns a new `challenge`. Send it and a TOTP or unused recovery code to
  `POST /v1/auth/totp`. Challenges last five minutes and are consumed on an attempt. A code
  step cannot be reused. Synchronize clocks. A second owner may reset a lost factor through
  `POST /v1/admins/{id}/totp/reset` with a reason, invalidating recovery codes and sessions.
- Keep the resulting opaque token in a Secure, HttpOnly, SameSite=Strict cookie with
  `Path=/admin`. The server forwards it as a bearer credential. Use `GET /v1/auth/me` for
  the account and permission list. `POST /v1/auth/logout` ends the session. The maximum
  lifetime is 12 hours and the idle deadline is 30 minutes. SSE heartbeats do not renew it.
- Five failures for a name or thirty from a peer lock sign-in for the remainder of the
  ten-minute window. Challenge and password requests also share a cap of 40 per name and
  100 per peer per window. Throttles and pending challenges are local to this process.

## Reverse proxy

Publish only the site's `/admin` routes. Keep the API on loopback, an isolated service network
or a private tunnel. Restrict the reverse proxy to the panel server. Verify the API's certificate
and hostname with a private CA or use an explicit pin. Use a matching private DNS certificate
when the proxy requires a hostname. Never disable certificate validation. Forward Authorization
and the mutation header, allow DELETE bodies and disable buffering and caching for the event
stream. Allow more than 15 seconds between SSE reads. Never capture bodies, cookies, query
strings or credentials in access or error logs.

The API uses the TCP peer for rate limiting and audit by default. Set `API_TRUSTED_PROXIES`
only for exact, controlled immediate peers. Configure that peer to **overwrite** X-Forwarded-For
with one verified numeric address. Address chains and untrusted peers are ignored.

## Region authority and player reports

Use the server's `scope` from `GET /v1/servers` for grants. It is the SHA-256
hex digest of the UTF-8 string `region/name/port` from its registration. Keep
that combination unique and stable. Changing it creates a new scope. Only a
region authenticated with the official deployment credential and opted into
admin actions receives scoped grants and can submit game decisions. The
all-in-one process supplies its local credential. Treat every holder of this
credential as a trusted operator. Keep it separate from public registration keys.

A panel owner can call `POST /v1/server-roles` with `scope`, `account` and
`role` or use the host command `server-role <account> <scope> <owner|admin|player>`.
The player role clears a grant. This grants no panel login. The CLI and panel
write the same role table. The API refreshes policies after changes and checks
for host changes once a minute.

| Authority in the region | Actions |
|---|---|
| Owner | Delegate and revoke region admins, ban a network, and perform admin actions |
| Delegated admin | Ban a public key or installation, mute text or voice independently and kick |
| Original game creator | Kick lower ranks from that game while a member |
| Current simulation host | Kick ordinary players from that game |
| Player | Report another member of the same lobby or party |

A sanction requires a lower-ranked target. A web kick checks the affected
region. Hub-wide sanctions check all regions. Web owners are protected from
in-game sanctions, and only a region owner can sanction a web moderator or
admin in game. Reports may concern any other rank.
Election changes only the host. Creator rights stay with the original session
through a verified resume and lapse on departure. A split-screen kick removes
the target connection. The region binds actions to current session ids. The API
serializes them with panel and CLI decisions, checks durable ranks again and
writes the result to the existing audit transactionally. A retry of the same
request returns the recorded outcome. A standalone deployment without the
authenticated admin link supports only its existing host kick and local log.

In-game mutes and bans last at most seven days and apply only to that scope.
The current menus use one hour for a mute and one day for a ban. An installation
ban follows that installation id. A new device has a different id. Use a key
ban for a signed player across devices. Network bans affect shared addresses.
In-game network bans use /24 for IPv4 and /64 for IPv6. The panel accepts
numeric CIDR, normalizes host bits and requires owner access. The panel masks
device and address values for viewers and moderators. An empty scope indicates
a hub-wide decision.

Staff with ban permission can transcribe an appeal using `POST /v1/appeals`
with a ban id and message. An admin or owner decides it once with the appeal
id, acceptance flag and reason. Accepting revokes the original ban and refreshes
the policy. A banned player needs no account on the administration service.

### Report evidence and retention

Ordinary chat stays out of telemetry and durable storage. For each participating
recipient the region holds a rolling two-minute ledger of at most 10 KiB of
encoded evidence, including an allowance for framing. The server stamps each
forwarded CHAT2 message before local language and content filters run. A report
can cite up to twenty displayed messages from the target. The region verifies
the ids and digests against that recipient's ledger. Recent membership events
can fill remaining space for up to sixty seconds. Voice audio never enters the
ledger. Report submission is the exception to ordinary chat privacy.

`GET /v1/reports` requires personal-data access and records a reveal. Evidence
is confined to this installation's authorized staff. The recorded bytes use
standard Base64 with SHA-256 over that encoded string. The action audit contains
the reason, scope, room and identifiers, without the message bodies. Reports
also preserve both session ids to distinguish guests with account id zero. Duplicate
submissions with the same reporter, target, reason and evidence share one report.
The API removes submitted evidence after 90 days and request ids after
365 days on its minute sweep. V61 restores unconditional audit protection
after V31. All audit rows are permanent. Apply equivalent retention to backups. Keep peer
addresses out of routine proxy access logs. The protected operator audit and
live personal-data views have separate access controls.

Flyway V30 and V31 extend the existing administration store. PostgreSQL
transactions and policy reload on startup cover crash recovery. The local H2
mode retains the existing process-lifetime limitation.

## Telemetry and retention

The API polls every two seconds. Region heartbeats default to five seconds. The live
dashboard can lag by both intervals. The hub holds 4,096 recent events. A reconnect uses its
cursor, and a long outage can lose samples. Counts from third-party regions are self-reported.
A missing report is different from a player count of zero. An action is successful when the
owning region acknowledges it. A timeout leaves the outcome uncertain. A drain lasts until
the game process restarts. Committed policy changes retry on reconnect. Look for
`POLICY_PENDING` in overview alerts. Servers declining actions continue to enforce local
rules. Hub bans still apply at hub login and token verification.

- Room ids combine the registration id and party code. Use the returned member `handle`
  for kicks, including `guest-<session>`. Durations use seconds and dates use UTC.
- `rtt` is a TLS handshake estimate, including processing time. Probe echo variation gives
  jitter. A probe-only sample also includes the client's scheduling interval. Missing values
  are -1. UDP fallback uses movement and legacy state downlinks. Voice counts accepted
  frames. Message bodies, voice samples, login proofs and private keys stay out of telemetry.
- A keepalive timeout contributes a suspected hang to the crash series. Offline conversion
  counts a started party losing its host without a successor with players remaining. Neither
  event confirms the client's subsequent local state.
- Minute aggregates retain sample weights. Hourly rows include peaks. A day is UTC. Disc,
  region and mod mixes count observations. New and returning players use first observation
  in retained activity. Retention measures the fraction of today's observed accounts also
  observed yesterday. Group and bucket options are in the [OpenAPI file](api/openapi.yaml).
- Scoreboards use the hub's `games` ids. Regions capture `live-<id>` matches at
  state transitions, including short matches between polls. A region failure before its next
  report can lose a completion. These matches include room events and participants.
  The existing scoreboard packet has no party id. The API keeps the two sources separate
  and does not guess a winner or associate evidence by a name alone.
- `TELEMETRY_RETENTION_DAYS` defaults to 90 for event, activity, minute and hourly data.
  Completed match history, identity records, moderation and append-only audit have separate
  lifetimes and are never pruned by this sweep. Plan database storage and backups accordingly.
- Responses carry readable names next to the raw codes: `gameName`, `discName`, `modSetName`, `mapName`,
  `modeName`, `serverName` and a room's own `name` (its description, or `Room <code>`). The name table lives in
  `Names.java` and is returned whole by `GET /v1/catalog`. A code the table lacks reads `Unknown (code)`. A game
  without maps or modes (Ratchet & Clank, Going Commando) reports null names, and an Up Your Arsenal room that
  has not chosen a map reads `Not chosen yet`. Up Your Arsenal's maps are its levels 40 to 55 and its modes are
  0 Siege, 1 Capture the Flag and 2 Deathmatch. Add a new game's names in `Names.java` and in the catalog docs.

## Signed results, social homes and menus

See the [HTTP contract](api/openapi.yaml) for request fields and permissions.
The signed result views use the shared PostgreSQL index or a co-located
memory hub. Verification checks signature, plausibility and indexed identity
at read time. The points ranking comes from the hub's trusted rebuild.
Only eligible submissions acquire a match-linked receipt. Retries increment
the signature and route counter. Older matches have no invented receipts.

The authenticated API asks the primary for social views. The API database
role needs no access to sealed homes. Clan removal follows normal leadership
succession. An administrative recovery veto signs the ordinary cancel record
with the ordering hub key. The same seven-day block applies. A client cannot
submit a replacement on this path. Deploy the new journal reader on replicas
before issuing a hub veto. Mirrors show a digest of the configured endpoint,
pending work and delivery outcomes since startup.

The host can use the existing kick on a present or held session. With
`FAIRPLAY_AFK=true`, sustained neutral reports on every seat classify a
host decision as HOST_IDLE. A held seat is HOST_AWAY. Silence alone never
counts as inactivity. Managed regions await the audited decision and
recheck the target and observed state before removal. Standalone regions
record the decision locally. There is no idle timer that issues kicks.

## Fair play and evidence

Apply Flyway V50 before starting the updated API. The region, hub and API can
then use the optional `flags` collection on telemetry V1. Old senders omit it
and old hubs ignore it. Each report holds at most 64 flags separately from
ordinary events. If the region's queue fills it drops the oldest flag and logs
`Fair drop` at debug level. The hub validates the source, identities, shape
and bounded samples before assigning its existing event sequence. Third-party
regions remain responsible for the truth of their own telemetry.

The Fair play page in `openrac-site` uses the [OpenAPI contract](api/openapi.yaml).
The original events view stays available.

- `GET /v1/fairplay/events` keeps its existing fields and filters. The same
  retained row has the same `id` in `GET /v1/fairplay/flags`. Filter flags by
  `server`, `source` and UTC `from`. Forward `nextCursor` as `cursor`.
- `GET /v1/fairplay/flags/{id}/evidence` adds the relevant round, duration or
  [sample history](protocol.md#fair-play-observations). After V62 an official
  observation with a matching indexed result can include `signedResult`.
  The API checks its signature, UUID, time, account and available map, mode
  and seat. The result establishes participation only. It does not validate
  a claim. Delivery can lag the flag. A removed envelope, an untracked match
  or a separate memory-only API leaves this field absent. Both reads require
  `READ`. The normal telemetry sweep deletes evidence, reporter linkage and
  retained match counts. No raw input values, voice or chat are collected.
- `POST /v1/fairplay/flags/{id}/review` requires `FAIRPLAY_REVIEW` (admin or
  owner), the usual admin header, a reason and a verdict. A reviewer cannot
  adjudicate their own account's claims or flags against their account.
  Only a pending player claim can be reviewed. A second decision returns 409.
  Decisions write to the existing audit log in the same transaction.
  No verdict sends an enforcement command or edits bans.

| Source | Meaning |
|---|---|
| `PLAYER_CLAIM` | One attributed host-to-peer or peer-to-host observation. Verify the triggering sample against its context before deciding. |
| `SERVER_GAP` | The region measured at least 3 s between admitted player-state frames on the same connection, including verified movement over UDP. Reported on resumption at most once per minute. |
| `SERVER_INTEGRITY` | An outvoted answer. Ties and silence remain in match telemetry and carry no trust penalty. |
| `SELF_IDLE` | With `FAIRPLAY_AFK=true`, 120 s of neutral self-reports at five-second intervals with continued movement traffic. A missing summary for over 8 s, a three-second traffic gap, active input or a generation change resets the timer. An uninterrupted interval produces one flag per seat. |

Traffic intervals use monotonic time. Dates, account age and retention use UTC.
Trust is a per-registration view of an authenticated account on a single registration.
The scope combines hub boot and server id, so re-registration starts fresh and
a reused numeric id cannot inherit reputation. The score starts at 50, adds up
to ten days of age and twenty distinct match participations, subtracts up to
five kicks and ten points per confirmed incident, adds the rounded reporter
adjustment `20 × (accuracy − 0.5)` and stays within 0–100. Match counts come
from the region's recorded completions. They are not verified scores.

Only the first accepted claim in the minute receives a reporter weight.
The weight at receipt is `(confirmed + 2) / (confirmed + false + 4)` using
previously reviewed reports by that account on this registration. Unkeyed
reporters get 0.25. Inconclusive decisions and unreviewed claims leave accuracy
unchanged. A flag count alone never lowers a score. Ordinary rooms ignore scores.

An official region with admin actions can set `TRUSTED_MIN_SCORE` to 1 through
100. Zero disables trusted rooms by default. The API sends only current accounts'
scores over the authenticated link, at most once every five seconds. A trusted
room requires a qualifying account for creation, listing, joining, reservation
confirmation and resume. Wait for the first heartbeat and score refresh after
login. Guests, expired scores (30 seconds) and disconnected regions fail closed.
No score change ejects a seated player or creates a sanction.
