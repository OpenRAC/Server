# OpenRAC multiplayer admin | Server handoff

Branch `feat/admin-api` starts at `0754875`. All changes are local to this clone.
The [OpenAPI contract](docs/api/openapi.yaml) defines 36 operations on 32 paths.
All requested routes are present. The extra operation resets another operator's TOTP.

## Run

Use Java 25 from the repository root. For a persistent deployment, configure PostgreSQL
as described in [database.md](docs/database.md) before starting the hub.

```sh
./gradlew :hub:buildHubJar :api:buildApiJar :server:buildServerJar
./scripts/run_server.sh --mode all
```

Register a hub account, then use another terminal on the host.

```sh
./scripts/admin.sh grant account-name owner
./scripts/admin.sh list
```

Use `GET /v1/health` over HTTPS on `127.0.0.1:7180` with the API certificate trusted.
Check `api`, `hub` and `db` individually. `MEMORY` means all administrative state is ephemeral.
The CLI also supports `revoke account-name`. Keep a second enrolled owner.

For separate processes, start the hub first for migrations, pin the hub certificate, allow
the API's raw public Ed25519 key in the hub's `ADMIN_KEYS`, then use `MODE=api` and
`MODE=region`. The API retries while waiting for the allowlist. Run one API poller per hub.
The [operator guide](docs/admin.md) covers Compose, public key extraction, TOTP backup,
loopback deployment, reverse proxies and recovery. The [configuration reference](docs/configuration.md)
lists all seven new settings. Only the website server needs access to the API.

## Implementation

- `services/api` provides TLS 1.3, Netty HTTP/1.1, JSON routing, SSE, role authorization,
  throttling, sessions, audit, moderation, historical queries and 21 analytics metrics.
  Mutations require `X-OpenRAC-Admin: 1` including before login. The panel supplies its own
  double-submit CSRF protection. Use `Authorization: Bearer` for authenticated calls.
- Hub migrations `V5__administration.sql`, `V6__protect_audit.sql` and `V7__telemetry_cursor.sql`
  create the tables, reject audit updates, deletes and truncation, and checkpoint event
  ingestion alongside evidence and aggregates. The hub runs Flyway. The API opens its own
  pool or uses private H2 memory storage. Game servers need no database credentials.
- [Packet 25](docs/protocol.md#operator-link-and-telemetry) authenticates the API over the
  verified TLS hub connection. Region registrations negotiate telemetry and action bits.
  The hub checks the source registration of each receipt. Only the active hub link can
  deliver commands to a consenting game server. Active policy covers login, room access,
  chat, voice, signups, MOTD, maintenance, player and room limits.
- The game server reports session counters, room state, participant changes, completed
  matches and decoded outcomes. The hub retains 4,096 events. The API polls every two
  seconds, records UTC minute series and rebuilds hourly rollups. Event, activity and
  aggregate retention defaults to 90 days. Match history, audit and moderation persist.

## Panel integration and contract choices

The table spells out ambiguous fields, extensions and differences from the brief.
All paths below start at `/v1`. Success uses HTTP 200. List responses have `items` and an
optional string `nextCursor`. Pass that value back unchanged with the same filters.
The default limit is 50, maximum 100. Audit seeks below the last id so a new reveal cannot
shift subsequent pages. Other lists use decimal offsets. All timestamps are UTC ISO-8601.

| Resource | Request or response details |
|---|---|
| `POST /auth/login` | Send `username` and `password`. Receive `status` of `totp_setup_required` or `totp_required`, plus `challenge` and, for setup only, `provisioningUri`. The challenge is peer-bound for five minutes and consumed on an attempt. |
| `POST /auth/totp/setup` and `POST /auth/totp` | Send `challenge` and a string `code`. An unused recovery code also works on the second route. Response fields are `token`, `expiresAt` and `recoveryCodes`. Ten codes are shown on setup only. Idle and absolute lifetimes are 30 minutes and 12 hours. |
| `GET /auth/me` and `POST /auth/logout` | The account has `id` and `username`. The other fields are lower-case `role` and upper-case `permissions`. Logout accepts an empty body and returns `ok`. |
| `GET /servers`, `GET /rooms` and details | Server ids are numeric. `official` and `adminActions` are independent. `capabilities` is the negotiated mask. Room id is `<server>-<code>`. Host is the session id. Member `account` is zero for a guest. Use `handle` for kick, either decimal account or `guest-<session>`. Room details add `timeline`. |
| `POST /servers/{id}/notice` and `POST /servers/{id}/drain` | Notice takes `message`. Drain accepts an optional `reason` and lasts until restart. Both require a region receipt. |
| `POST /rooms/{id}/close` and `POST /rooms/{id}/members/{account}/kick` | Both require `reason` and a receipt from the owning region. |
| `GET /events/stream` | SSE includes `READY`, `HEARTBEAT`, `ADMIN_ACTION` with `action,target`, and named live events with `server,event`. Re-fetch live state on reconnect. Streams check expiry every 15 seconds without renewing idle time. |
| `GET /players` and details | `q` accepts name, id, root key or fingerprint prefix. Details include `names`, `playerKeys`, `identityLog`, `activity`, current `sessions` and PostgreSQL `loginHistory`. The account schema has no email. Address fields and IP ban values become `MASKED` without `PERSONAL_DATA`. Privileged responses containing addresses append `REVEAL`. |
| `POST /players/{id}/notes` and `POST /players/{id}/mute` | Notes use `note`. Mutes take `duration` in seconds and optional `chat`, `voice` and `reason`. Both channels default on. |
| `POST /bans` and `DELETE /bans/{id}` | Use lower-case `target`, string `value` (decimal id, raw player root or numeric address), `reason` and either `duration` in seconds or `permanent: true`. Revoke takes `reason`. Moderators can issue or lift bans of up to 604800 seconds. |
| `GET /matches` and details | Numeric string ids are hub scoreboards. `live-<id>` identifies a region completion. Score rows carry `accountId` and results. Region participants have `account,name` plus match-level `integrityRounds`, `integrity`, `disconnects` and `hostMigrations`. There is no common match id on the scoreboard packet. Two records can describe one match. No winner or linkage is inferred. |
| `GET /analytics/{metric}` | Use the lower-case metric names in OpenAPI. Buckets are `minute`, `hour` (default) or `day`. Results contain `time,group,value,samples`. `group` defaults to `all`. `GET /fairplay/events` supports `INTEGRITY`, `REFUSAL`, `MOD_REFUSAL` and `SUSPICIOUS`. Five attributed relay refusals in five minutes trigger a suspicious event. |
| `GET/POST/DELETE /admins` | Admin and owner only. Use numeric `account` plus lower-case `role` on grant and `account` on revoke. Only owners manage admins or other owners. No web bootstrap, self-edit or removal of the last owner. Changes invalidate sessions. |
| `POST /admins/{id}/totp/reset` | Extra owner-only operation under `KEYS`. Requires `reason` and revokes another operator's sessions, TOTP and recovery codes. Infrastructure signing identities remain host-managed. |
| `GET /settings` and `PATCH /settings` | Partial writes use `motd`, `signupsOpen`, `maintenance`, `maintenanceMessage` and `limits.maxPlayers` or `limits.maxRooms`. A zero limit leaves that cap disabled. Maintenance needs a nonblank message. |

Permissions are cumulative. Viewer gets `READ`. Moderator adds `KICK`, `MUTE`, `NOTICE`, `BAN`
and `NOTES`. Admin adds `BAN_PERMANENT`, `CLOSE_ROOM`, `DRAIN`, `PERSONAL_DATA` and
`MANAGE_MODERATORS`. Owner adds `MANAGE_ADMINS`, `SETTINGS` and `KEYS`.

Failures contain `error.code` and `error.message`. The optional `details` field is currently omitted.

| HTTP | Codes |
|---|---|
| 400 | `BAD_REQUEST`, `BODY_TOO_LARGE` |
| 401 | `UNAUTHORIZED` |
| 403 | `FORBIDDEN`, `ADMIN_HEADER_REQUIRED` |
| 404 | `NOT_FOUND`, `SERVER_NOT_FOUND`, `ROOM_NOT_FOUND`, `MEMBER_NOT_FOUND` |
| 409 | `LAST_OWNER`, `HOST_PASSWORD_REQUIRED`, `ACTIONS_DISABLED`, `ACTION_TIMEOUT`, `ACTION_FAILED`, `UNAVAILABLE` |
| 422 | `INVALID_INPUT` |
| 429 | `RATE_LIMITED` |

## Deployment differences and limitations

- V4 allows key-only accounts without password hashes. Legacy operators use the existing
  bcrypt hash. A host grant for a key-only account prompts interactively for a separate
  bcrypt credential. First provision these accounts on the host before changing roles on
  the web. Back up the API Ed25519 identity because it also protects sealed TOTP seeds.
- Without PostgreSQL, the CLI connects to a private Unix socket on the running API host.
  Separate memory processes mirror public account and identity information only. Their
  legacy passwords and in-process scoreboards are unavailable to the isolated API.
  Use all mode to share those in-memory records. Throttles and challenges are process-local.
- `MODE=all` pins its local API and opts its region in. Other regions require
  `ADMIN_ACTIONS=true` for commands and policy. Compose opts its bundled region in.
  `OFFICIAL_SERVER_KEY` marks trusted external regions. A reporting region can misstate
  its own observations. The hub independently enforces its login rules.
- Durable changes can take effect after reconnect. Check `POLICY_PENDING`. A live action
  timeout is inconclusive. Down counts depend on registrations observed since startup.
  Bounded buffers, a long outage or a region crash before its next report can lose events.
  Counter deltas and live views are sampled. The event cursor survives API restarts.
- RTT uses handshake timing and probe echoes. Jitter uses echo variation. Missing samples
  are -1. Client timeouts count as suspected hangs. Offline conversion means a started room
  lost its host without a successor and still had members. Neither signal proves client
  state. Accepted mod declarations are `NONE` or `UNKNOWN` under the existing admission
  policy. A family without game-specific map or mode data reports zero. Retention measures
  the fraction of today's observed accounts also observed yesterday within retained activity.
- The lead's Linux run with two game servers, a deployed panel and screenshots remains
  outstanding. No production services were contacted or deployed.

## Verification

`./gradlew --offline --console=plain --no-watch-fs build --rerun-tasks` passed on Java 25.
All 52 tasks executed. The JUnit XML reports contain the following counts.

| Module | Passed | Failed | Skipped |
|---|---:|---:|---:|
| common | 50 | 0 | 0 |
| hub | 50 | 0 | 0 |
| server | 214 | 0 | 0 |
| api | 14 | 0 | 0 |
| **Total** | **328** | **0** | **0** |

- The starting modules contributed 314 tests in these reports, including all 11 conditional
  PostgreSQL tests. `scripts/check_tests_ran.py` also confirmed the API persistence test.
  No existing test was removed or disabled.
- Native PostgreSQL initialization could not allocate shared memory in this environment.
  Used ephemeral PGlite PostgreSQL 19 over a loopback JDBC socket via `TEST_DATABASE_URL`.
  Migrations V1 through V7 ran with Flyway session advisory locks for the embedded engine.
  The isolated family migration test uses that lock mode too. Production migration locking
  is unchanged. Flyway warns that its latest verified PostgreSQL version is 18.
- The TLS integration test started a hub, game server and API, checked invalid links, logged
  in a generated account, observed room and session state plus SSE, exercised mute, notice,
  a short match, kick, close, drain and ban, then verified subsequent admission was denied.
- OpenAPI validation, Compose configuration, shell syntax, repository conventions, Markdown
  links and whitespace checks passed. The temporary database was stopped after testing.
