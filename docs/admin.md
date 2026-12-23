# Multiplayer administration

The embedded admin page and [private v1 API](api/openapi.yaml) have separate TLS 1.3 listeners.
Both use the same authorization, rate limits and audit log. Start one API per hub. A poller
consumes the hub's event cursor and maintains the historical tables. The game server
can run without PostgreSQL.

For game menus, private region policy and list publishing, see [In-game moderation](game-moderation.md).

## One machine

Use Java 25 and run from the repository root. Place local settings in the ignored `.env`.
Set `DATABASE_URL`, `DATABASE_USER` and `DATABASE_PASSWORD` for persistent deployments.
Use an access-controlled credential file or the service manager's secret store. Keep credentials
out of command lines and logs.

```sh
./gradlew --max-workers=4 :api:runAdmin
```

This starts a hub, an opted-in game server and the API on `127.0.0.1:7180`. Registration and
admin traffic use real TLS connections over loopback. The local hub trusts this process's
API identity and verifies a process-local region credential. No public port is needed for
operator access. Use `GET /v1/health` to check the API, DB and hub individually.

Register an account with this hub. In another terminal at the repository root run
`./scripts/admin.sh grant account-name owner` with that name. See [First owner and roles](#first-owner-and-roles)
for password setup. Open **https://127.0.0.1:7771/admin/** on the server machine.
Use the hub username and admin password. Enter the displayed setup key in an authenticator,
enter its current six digits and save all ten recovery codes offline. The next sign-in takes
a fresh authenticator code or a single recovery code.

Both listeners use the API certificate. For the generated certificate compare the SHA-256
fingerprint in the browser with the output below on the server. Trust the verified public
certificate in your local browser or supply a trusted chain and private key using
`TLS_CERT` and `TLS_KEY`. The generated leaf covers localhost, 127.0.0.1 and ::1.
Keep all private keys on the host.

```sh
openssl x509 -in data/tls/api/public/cert.pem -noout -fingerprint -sha256
```

The page defaults to `ADMIN_WEB_BIND=127.0.0.1` and `ADMIN_WEB_PORT=7771`. The launcher
also uses 7771 for mod sets. The command above sets `HTTP_PORT=7772` for that store.
Keep the store on 7771 if existing clients need it. With an unchanged `--mode all` and
both ports set to 7771, the page moves to **https://127.0.0.1:7772/admin/**. The startup
log prints its address. With separate processes on one host set the ports explicitly.

For a packaged deployment the equivalent commands are

```sh
./gradlew --max-workers=4 :api:buildApiJar :server:buildServerJar :hub:buildHubJar
java -Dio.netty.bootstrap.extensions=serviceload -jar services/server/build/libs/openrac-server-1.0.0.jar --mode all --http-port 7772
```

Gradle compiles strict TypeScript with a pinned build dependency. It uses installed Node
or downloads a local distribution. The resulting page, styles and script ship in both jars.
The browser needs only the page's origin. No JavaScript runtime or package manager is
required on the deployed server.

## Using the page

- **Overview** shows current players, games, incoming and outgoing traffic, speakers and
  the registered regions. Player and game counts cover the hub. Local measurements cover
  the game server in the same process.
- **Games** expands each roster for kicks. Closing ends the room. A broadcast reaches
  everyone on the named managed server. The panel hides commands on read-only regions.
- **Players** lists ping, self-reported platform and controls, party and time online.
  Private cards display Hidden. A web role grants panel access. A game role applies only to the selected registration.
  Choose the mute channel, duration and reason, or ban an account. Guest kicks use
  the current session. The server rechecks authority before committing each change.
- **Reports** shows pending submissions first. Expand a receipt to inspect the message
  or party event and digest. An uninvolved admin or owner can accept or dismiss once
  with a reason. This records a decision in the audit log. Any sanction is a separate action.
- **Bans** adds and lifts bans. It shows subscribed issuers and their freshness.
  Owners can subscribe and unsubscribe. **Log** pages through the audit trail.
- **Live chat** shows accepted messages and quick replies as they arrive. Only an
  authorized open view receives text. The tab keeps up to 80 rows and clears them when
  leaving the view. There is no server transcript, replay or audio capture. Reports
  separately preserve the evidence a player submits. Speakers reflect accepted voice
  frames in the last half-second sample.
- **Settings** lets owners change the message of the day, signups, capacity limits and
  maintenance. Game admission passwords, locks and rules remain startup settings
  (`SERVER_PASSWORD`, `SERVER_LOCKED` and `SERVER_RULES`).

Each tab has one event stream. The last disconnect removes the traffic observers and
stops sampling unless metrics are enabled. Hub policy synchronization, report handling,
history and expiry continue independently. A separate API process lacks the local game
feed. It shows unknown card fields and unavailable traffic and speakers, and has no live
chat text. Use the combined server for the local views.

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
| `moderator` | Live chat, kick, notice, chat or voice mute, player notes, bans and unbans up to seven days |
| `admin` | Longer and permanent bans, close room, drain, report decisions, personal data, clan moderation and managing moderators and viewers |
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
`Content-Type: application/json`. Native clients send the username and password to
`POST /v1/auth/login` and use a bearer after the second factor. The browser uses the
same operations below `/admin/api/`. It first obtains a nonce cookie and a session-bound
token from `GET /admin/csrf`. Every browser write also requires `X-CSRF-Token`. The token
changes after login. The page keeps it in memory and never exposes the bearer to scripts.
The private port ignores browser cookies.

- `totp_setup_required` returns `challenge` and `provisioningUri`. Render the URI locally
  without a third-party QR service. Send `challenge` and the six-digit string `code` to
  `POST /v1/auth/totp/setup`. Store the ten returned recovery codes offline immediately.
- `totp_required` returns a new `challenge`. Send it and a TOTP or unused recovery code to
  `POST /v1/auth/totp`. Challenges last five minutes and are consumed on an attempt. A code
  step cannot be reused. Synchronize clocks. A second owner may reset a lost factor through
  `POST /v1/admins/{id}/totp/reset` with a reason, invalidating recovery codes and sessions.
- The page stores the opaque token in a Secure, HttpOnly, SameSite=Strict cookie with
  `Path=/admin`. The server forwards it as a bearer credential. Use `GET /v1/auth/me` for
  the account and permission list. `POST /v1/auth/logout` ends the session. The maximum
  lifetime is 12 hours and the idle deadline is 30 minutes. SSE heartbeats do not renew it.
- Five failures for a name or thirty from a peer lock sign-in for the remainder of the
  ten-minute window. Challenge and password requests also share a cap of 40 per name and
  100 per peer per window. Throttles and pending challenges are local to this process.

## Opening a port

For local use leave the firewall closed. For a private management network set
`ADMIN_WEB_BIND` to the host's management address in `.env`, set `ADMIN_WEB_PORT` to
an unused port and restart. Install a trusted certificate for the name you will use.
Allow inbound TCP on that port only from operator addresses. For example, on a host
using UFW with the page on 7771 and the operator at 192.0.2.12, run
`sudo ufw allow from 192.0.2.12 to any port 7771 proto tcp` after substituting the real
operator address. Keep the private JSON API port 7180 off the public network.

## Reverse proxy

The [Compose override](admin/compose.yml) adds a loopback mapping on host port 7772.
The game server keeps its existing public mod-set port. Follow [Docker Compose](#docker-compose)
to authorize the API and [First owner and roles](#first-owner-and-roles) to grant access.
Run the following from the repository root for local access at **https://127.0.0.1:7772/admin/**.

```sh
docker compose -f docker-compose.yml -f docs/admin/compose.yml up -d --build
```

For automatic HTTPS point a dedicated DNS name to the host and put
`ADMIN_HOST=admin.example.org` in `.env` with that name. Allow inbound TCP 80 and 443
for certificate issuance and HTTPS, and restrict panel access to operators at your edge.
After the API creates its certificate, copy only its public leaf and start the optional
[Caddy service](admin/Caddyfile). The example uses the generated upstream certificate.

```sh
mkdir -p data/admin-proxy
docker compose cp api:/app/data/tls/api/public/cert.pem data/admin-proxy/cert.pem
docker compose -f docker-compose.yml -f docs/admin/compose.yml --profile proxy up -d caddy
```

Open `https://admin.example.org/admin/` with your hostname. Refresh the pinned public
file and recreate Caddy on upstream certificate changes. If using a managed upstream
chain, configure its CA and set `tls_server_name` to the certificate name.

Publish only the site's `/admin` routes. Keep the API on loopback, an isolated service network
or a private tunnel. Restrict the reverse proxy to the panel server. Verify the API's certificate
and hostname with a private CA or use an explicit pin. Use a matching private DNS certificate
when the proxy requires a hostname. Never disable certificate validation. Forward cookies
and both mutation headers, allow DELETE bodies and disable buffering and caching for the event
stream. Allow more than 15 seconds between SSE reads. Never capture bodies, cookies, query
strings or credentials in access or error logs.

The API uses the TCP peer for rate limiting and audit by default. Set `API_TRUSTED_PROXIES`
only for exact, controlled immediate peers. Configure that peer to **overwrite** X-Forwarded-For
with one verified numeric address. Address chains and untrusted peers are ignored.

## Prometheus

Set `ADMIN_METRICS=true` and restart to serve Prometheus text 0.0.4 on the **private API port**.
The path returns 404 by default. Scraping requires no session, so restrict the listener to
trusted peers. Caddy does not proxy it. For a generated certificate, check it locally with

```sh
curl --cacert data/tls/api/public/cert.pem https://127.0.0.1:7180/metrics
```

`openrac_players`, `openrac_games` and `openrac_hub_up` reflect the latest hub snapshot.
`openrac_drops_total` counts reported refusal events including their multiplicity, and
`openrac_flags_total` counts fair-play flags. These process counters reset on restart.
They exclude unreported network loss. No series contains names, addresses, chat or account ids.

When `openrac_local_feed_up` is 1, the exporter also reports `openrac_speakers`,
`openrac_incoming_bytes_per_second`, `openrac_outgoing_bytes_per_second` and
`openrac_udp_measured`. Half-second rates count connected game TCP frames above TLS.
The Java option `-Dio.netty.bootstrap.extensions=serviceload` also includes sealed game
datagrams, excluding IP and UDP headers. The page labels TCP-only rates explicitly.
See the [relay load test](relay-load.md) for measured wire costs including IPv4 headers.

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
| Original game creator | Remove lower ranks and mute their chat or voice for the current game |
| Current simulation host | Remove ordinary players and change sides during staging |
| Player | Report another member of the same lobby or party |

The game server rechecks membership and rank when an action arrives. A split-screen
kick removes the whole connection. The original creator keeps game rights through
host election and a verified resume. Creator mutes end with the game. A delegated
admin can change a team in staging, require a rename, close games and review cases.
An owner can also restrict an exact IPv4 address or a network.

Panel roles and game grants are independent. A web owner is protected from
in-game sanctions. Only a regional owner can sanction a web moderator or admin
in game. A web kick checks the affected region. A hub-wide sanction checks all
regions. Players can report any other rank. A report alone never applies a sanction.

The [TLS game commands](protocol.md#game-administration) enforce the region's
own policy and write its local audit. A verified `SERVER_OWNER_KEY` works even
on a standalone installation. Local restrictions can be permanent or last
10 minutes, one hour, one day, one week or 30 days. A managed restriction from
the hub remains under hub control. The older PARTY ACTION protocol sends managed
decisions to the API for a second rank check and a transactional audit. Its
duration field is in seconds and caps restrictions at seven days.

An installation ban follows that installation id. Use a key ban for a signed
player across devices. Network bans can affect unrelated households. The game
uses /24 for IPv4 and /64 for IPv6. The panel accepts numeric CIDR, normalizes
host bits and requires owner access. It masks device and address values for
viewers and moderators. An empty scope indicates a hub-wide decision.

Staff with ban permission can transcribe an appeal using `POST /v1/appeals`
with a ban id and message. An admin or owner decides it once with the appeal
id, acceptance flag and reason. Accepting revokes the original ban and refreshes
the policy. A banned player needs no account on the administration service.

### Report evidence and retention

In combined mode, game reports and quick reports enter one queue in
`player_reports`. The game and panel use the same audit decision. The first
successful review closes the case in both places. Game case numbers, grouping
and movement samples live in `game_report_details`. A region holds at most
256 pending game cases. For 24 hours it accepts one per game and target, or
one per reporter and target in the lobby. A review adjusts regional trust.
Neither party to a case may decide it.

The region keeps a two-minute receipt ledger of at most 10 KiB per recipient.
A quick report cites up to twenty displayed messages from the target by id
and digest. Recent membership events can fill remaining space for up to
sixty seconds. Packet 31 returns the original displayed bytes with each id.
The region verifies delivery before saving evidence. A game reviewer can see
CHAT2 and validated movement observations. The panel can display submitted
chat, private-message receipts and membership events. Live chat excludes
whispers. Voice audio never enters the ledger. See [game evidence](game-moderation.md#review-evidence)
for observation limits and explicit forwarding to a signed list issuer.

`GET /v1/reports` requires personal-data access and records a reveal. The
recorded bytes use standard Base64 with SHA-256 over the encoded string.
Ordinary telemetry and action audits exclude message bodies. Reports preserve
both session ids to distinguish guests with account id zero. Submit a web
decision with `POST /v1/reports/{id}/review`, `decision` set to `accept` or
`dismiss`, and a `reason`. The list returns `PENDING`, `REPORT_ACCEPT` or
`REPORT_DISMISS`. A repeated web decision returns 409. A participant receives 403.

A separate region keeps its own game queue under `MODERATION_DIR`. A managed
region can send legacy reference reports to the hub. Those are deduplicated
by reporter, target, reason and evidence. Keep regional files private and
back up the policy and audit together.

The API removes submitted evidence after 90 days and request ids after
365 days on its minute sweep. V61 restores unconditional audit protection
after V31. All audit rows are permanent. Apply equivalent retention to backups. Keep peer
addresses out of routine proxy access logs. The protected operator audit and
live personal-data views have separate access controls.

Flyway V30 and V31 extend the existing administration store. PostgreSQL
transactions and policy reload on startup cover crash recovery. The local H2
mode retains the existing process-lifetime limitation.

## Telemetry and retention

The page reads `GET /admin/api/events/stream`. Native clients can open
`GET /v1/events/stream` with their bearer. Append `?chat=true` to request the separate
`LIVE_CHAT` permission check. `PULSE` carries counts and traffic, `CHAT` carries new
messages for those subscribers, and `EXPIRED` ends a revoked or timed-out session.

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
