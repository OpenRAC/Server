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
   A region can opt in without being official. Legacy registrations remain visible with no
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
| `admin` | Longer and permanent bans, close room, drain, personal data and managing moderators and viewers |
| `owner` | Manage admins and other owners, reset another operator's factor and edit settings |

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

## Fair play and evidence

Apply Flyway V50 before starting the updated API. The region, hub and API can
then use the optional `flags` collection on telemetry V1. Old senders omit it
and old hubs ignore it. Each report holds at most 64 flags separately from
ordinary events. If the region's queue fills it drops the oldest flag and logs
`Fair drop` at debug level. The hub validates the source, identities, shape
and bounded samples before assigning its existing event sequence. Third-party
regions remain responsible for the truth of their own telemetry.

The Fair play page uses the [OpenAPI contract](api/openapi.yaml). The site
change is supplied as [a patch](api/fairplay-panel.patch) for the separate
`openrac-site` checkout. The original events view stays available.

- `GET /v1/fairplay/events` keeps its existing fields and filters. The same
  retained row has the same `id` in `GET /v1/fairplay/flags`. Filter flags by
  `server`, `source` and UTC `from`. Forward `nextCursor` as `cursor`.
- `GET /v1/fairplay/flags/{id}/evidence` adds the relevant round, duration or
  [sample history](protocol.md#fair-play-observations). Both reads require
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
| `SERVER_INTEGRITY` | A nonpassing challenge round. A tie or silence is distinct from a mismatch. The existing vote rules are unchanged. |
| `SELF_IDLE` | With `FAIRPLAY_AFK=true`, 120 s of neutral self-reports at five-second intervals with continued movement traffic. A missing summary for over 8 s, a three-second traffic gap, active input or a generation change resets the timer. An uninterrupted interval produces one flag per seat. |

Traffic intervals use monotonic time. Dates, account age and retention use UTC.
Trust is an advisory view of an authenticated account on a single registration.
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
unchanged. A flag count alone never lowers a score. No score controls admission.
