# Configuration

Settings live in `.env.defaults` at the repository root. The hub, API and game server read the same
file, each the settings it knows. Put local changes in a `.env` beside it (ignored by git); it
overrides the defaults, and command-line pairs override both: `--port 9000` sets `PORT`,
`--max-party-size 2` sets `MAX_PARTY_SIZE`. In the Docker image, `.env.defaults` is built in; mount
a `.env` at `/app/.env`, or pass `-e KEY=value` or `--key value`.

"Hub" below means the hub jar, or a game server in `MODE=all`.

## Connectivity and hosting

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `NAME` | `OpenRAC Server` | game server | The process's name in its own logs |
| `HOST` | `0.0.0.0` | both | The address to listen on (`0.0.0.0` for every interface) |
| `PORT` | `7770` | game server | The game port, TCP and UDP |
| `HTTP_PORT` | `7771` | game server | The [mod set](mod-sets.md) port, HTTPS with optional legacy HTTP |

## TLS and signing keys

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `TLS_CERT` | empty | both | PEM chain, leaf first. Set with `TLS_KEY` or leave both empty for a persistent self-signed certificate |
| `TLS_KEY` | empty | both | Unencrypted PKCS#8 PEM private key, readable only by the service account |
| `TLS_DIRECTORY` | `data/tls` | both | Writable directory for service identities and generated certificates, with separate `server` and `hub` subdirectories |
| `TLS_NAMES` | empty | both | Extra DNS names or numeric addresses for a newly generated self-signed certificate, comma separated. It always names `localhost`, `127.0.0.1` and `::1`, so a website on the same host can verify the host name. An existing certificate is never rewritten: delete it to regenerate |
| `HUB_TLS_CERT` | empty | API, game server | Exact hub leaf certificate in PEM for a private registration link. Otherwise the hub must pass public CA and hostname verification. In `MODE=all` the local certificate is pinned automatically |
| `ALLOW_PLAIN` | `true` | both | Admit legacy clients on the same TCP ports for this release. Set to `false` to require TLS |
| `MAX_HANDSHAKES` | `128` | both | Pending connections per process, including clients that have sent nothing |

Restart after changing certificate files. Missing, incomplete or unreadable pairs stop startup.
The hub and game server each log their certificate and Ed25519 public key fingerprints.

## Hub and regions

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `MODE` | `region` | game server | `region`: register with the hub at `HUB_ADDRESS`. `all` runs that hub and the API in the same process. `api` runs only the API. Use `standalone` to run without a hub or `private` to also hide from automatic lists. See [architecture.md](architecture.md#modes) |
| `SERVER_RULES` | as in .env.defaults | game server | short rules shown before joining, 1 to 1024 printable UTF-8 bytes |
| `SERVER_PRIVACY` | as in .env.defaults | game server | privacy and retention notice under the same limit |
| `SERVER_RECOMMENDS` | empty | game server | up to eight comma-separated host:port or [IPv6]:port recommendations. Private servers return none |
| `SERVER_LOCKED` | false | game server | keep discovery open but close admission if no password is configured |
| `SERVER_PASSWORD` | empty | game server | require CHANNEL2 over TLS. Use a deployment secret of up to 16 printable ASCII characters for the disc keyboard |
| `REQUIRE_INTEGRITY` | true for regions with an official credential or an official combined hub, otherwise false | game server | Relay protocol 1 needs the game data check. Three consecutive missed votes with other traffic remove the member. Loading, silence and reconnects reset the count. |
| `ENFORCE_INTEGRITY` | true | game server | Whether a game data mismatch removes the member and a tie ends the match. When false both are only logged, with the start of each digest. Missed checks still follow `REQUIRE_INTEGRITY`. |
| `TRUSTED_MIN_SCORE` | `0` | official game server | Minimum score for trusted-only rooms, 1 through 100. Zero disables those rooms. Requires admin actions. |
| `SERVER_ALLOW_KEYS` | empty | game server | comma-separated verified public player roots. A nonempty list excludes guests and legacy sessions without a root |
| `HUB_ADDRESS` | `hub.openrac.dev:7177` | API, game server | The hub to register with |
| `REGION` | `LOCAL` | game server | The region's code, from the [list below](#region-codes). An unknown code stops the server with an error. Clients turn it into a name ("United States") |
| `SERVER_DESCRIPTION` | empty | game server | Public description, up to 192 printable UTF-8 bytes |
| `SERVER_MODES` | `7` | game server | Advertised modes, add Siege 1, CTF 2 and Deathmatch 4 |
| `LOBBY_ROOMS` | [14 names](lobby.md) | game server | Comma-separated public room names for Up Your Arsenal, up to 32 rooms of 64 players |
| `DEADLOCKED_LOBBY_ROOMS` | [16 names](lobby.md) | game server | The same for Deadlocked, whose players have rooms of their own |
| `SERVER_NAME` | empty | game server | The name clients show with the region, such as `Thyrannosis USA`: up to 32 printable ASCII characters (spaces allowed). Empty: clients show the region alone. Anything else stops the server with an error |
| `REGION_NAME` | unset | game server | Deprecated, read for this release only: while `REGION` is `LOCAL`, a `REGION_NAME` holding a code stands in for it, with a warning. A free-text name (`Europe`) stops the server; set `REGION` instead |
| `REGION_HOST` | empty | game server | The address players reach this server on. Empty: see [hub.md](hub.md#addresses) |
| `REGION_REPORT_SECONDS` | `5` | game server | Seconds between heartbeats to the hub |
| `HUB_NAME` | `OpenRAC Hub` | hub | The hub's name in its logs |
| `HUB_PORT` | `7177` | hub | The hub's port, TCP |
| `REGION_KEY` | empty | both | On the hub, the key every server must send (empty: any server may register). On a game server, the key it sends |
| `SERVER_TIMEOUT_SECONDS` | `20` | hub | Silence after which a server is dropped from the list |
| `HUB_REQUEST_BURST` | `10` | hub | Client requests in a burst, before login |
| `HUB_REQUEST_PER_SECOND` | `2` | hub | The steady rate before login; over it the hub answers `TRY_LATER` |
| `HUB_ACCOUNT_REQUEST_BURST` | `40` | hub | Client requests in a burst, once logged in |
| `HUB_ACCOUNT_REQUEST_PER_SECOND` | `10` | hub | The steady rate once logged in |

### Region codes

A region is a code, never free text, so that every client can name it in its own words. The codes
are kept once, in `services/common` (`Regions`):

- every ISO 3166-1 alpha-2 country code, in upper case: `US` (United States), `CA` (Canada), `MX`,
  `BR`, `GB` (United Kingdom, not `UK`), `DE`, `FR`, `ES`, `IT`, `NL`, `SE`, `PL`, `RU`, `JP`,
  `KR`, `CN`, `SG`, `IN`, `AU`, `NZ`, `ZA` and the rest of the standard's 249;
- `EU`: Europe as a whole, for a server meant for the whole continent (ISO reserves the code);
- `LOCAL`: a LAN party or a development box, the default.

Codes read in any case (`us` is `US`). A code, once listed, is never removed. Adding one means a
new server release, and clients show a code they do not know as the code itself.

## Administration

The [admin service](admin.md) uses the common TLS settings and `HUB_ADDRESS`. Its private
identity lives under `TLS_DIRECTORY/api`. `ALLOW_PLAIN` never applies to the API or ADMIN
packets. The game server and API use the same certificate verification rules for `HUB_TLS_CERT`.

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `ADMIN_METRICS` | `false` | API | Expose aggregate Prometheus text at `/metrics` on the private API port |
| `API_PORT` | `7180` | API | HTTPS port. Compose publishes this port on loopback and uses 7180 inside the network |
| `API_BIND` | `127.0.0.1` | API | Listen address. Compose uses all interfaces inside the container |
| `WEB_ORIGIN` | `http://localhost:3000` | API | Exact public website origin (scheme, host and non-default port, no path or trailing slash). Required on player writes, launcher polls and the website's staff sign-in |
| `API_TRUSTED_PROXIES` | empty | API | Comma-separated exact numeric peer addresses allowed to supply a single numeric `X-Forwarded-For`. Empty uses the socket peer |
| `ADMIN_KEYS` | empty | hub | Comma-separated raw Ed25519 public keys in lower-case hex. Empty denies remote APIs. All mode also pins its own API |
| `ADMIN_ACTIONS` | `false` | region | Opt in to hub commands and policy. All mode enables them. Compose opts its bundled region in by default |
| `NAMES_HUB_KEY` | empty | region | Hub signing public key as 64 lowercase hex digits. Required together with a readable `NAMES_INDEX` for official registration. An empty replica fetches a signed checkpoint from the hub |
| `NAMES_INDEX` | `names.mv` | region | Writable path to the verified name replica. Use `data/names.mv` inside the Compose container |
| `OFFICIAL_SERVER_KEY` | empty | hub, region | Private credential up to 256 UTF-8 bytes for the official flag. Unset marks external registrations third-party. Independent of `REGION_KEY` and action consent |
| `TELEMETRY_RETENTION_DAYS` | `90` | API | Days of aggregates, activity and events to keep, 1 through 3650 |

Keep the API listener private to the site server and trusted operators. Set
`WEB_ORIGIN` to the public HTTPS origin in production. The authenticated
API receives a fresh network comparison key from the hub on its private
TLS link. No separate network secret is configured. Upgrade both services
before enabling the new launcher prompt. Configure the site server
to verify the API certificate, validate the incoming browser origin, and replace
any incoming forwarded address with the actual client IP. Trust only the site's
socket peer in `API_TRUSTED_PROXIES`. A shared proxy address otherwise pools all
registration and sign-in limits. Use one API per hub for challenges and counters.
See [website accounts](accounts.md#website-sign-in) and [staff setup](admin.md#first-owner-and-roles).

## Accounts and stats

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `DATABASE_URL` | empty | hub, API | PostgreSQL JDBC URL, such as `jdbc:postgresql://localhost:5432/openrac`. Empty: accounts and stats live in memory. See [database.md](database.md) |
| `DATABASE_USER` | `openrac` | hub, API | The database user |
| `DATABASE_PASSWORD` | empty | hub, API | The database password |
| `DATABASE_POOL_SIZE` | `8` | hub, API | Pooled database connections |
| `MIN_PASSWORD_LENGTH` | `4` | hub | Minimum legacy game password length. Website passwords always need ten characters |
| `PASSWORD_COST` | `10` | hub, API | bcrypt cost (rounds as a power of two) |
| `SESSION_DAYS` | `30` | hub | How long a login's session token lasts |
| `LOGIN_FAILURES` | `10` | hub | Wrong passwords one address may send per window before it is told `TRY_LATER` |
| `LOGIN_WINDOW_SECONDS` | `600` | hub | The window for `LOGIN_FAILURES` |
| `ACCOUNT_THREADS` | `4` | hub | Threads for password hashing and database work |

## Logging

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `DEBUG_LEVEL` | `all` | all | The least important lines shown: `none`, `error`, `warning`, `info` (connections, moderation), `verbose` or `all` |
| `DEBUGGING` | `false` | all | `true` adds the debug lines (chat metadata, dropped datagrams), and with `DEBUG_LEVEL=verbose` also every game data packet and UDP state datagram |

Logging is coloured and levelled.

## Parties

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `MAX_PARTY_SIZE` | `4` | game server | Players per party, the host included |
| `FAMILY_PARTY_SIZES` | `rac3-60-1:24,rac3-pal-1:24,rac3-ntsc-1:24,rac4-60-1:24` | game server | Families whose games hold another number of players: `family:size`, comma separated, up to 24. 24 is what OpenRAC's games hold; an older build that holds fewer makes smaller rooms and is refused by larger ones |
| `MAX_DESCRIPTION_LENGTH` | `48` | game server | Characters in a party description |
| `MAX_LISTED_PARTIES` | `32` | game server | Parties one `LIST` or `LIST2` answer carries, capped at 32 |
| `MAX_ADVERT_LENGTH` | `512` | game server | Bytes of the advert a host may list its party with |
| `HOST_ELECTION_FAMILIES` | `rac3-60-1,rac3-pal-1,rac3-ntsc-1,rac4-60-1` | game server | Families whose parties go on when the host leaves without naming a successor: the member in the lowest slot hosts. Others end with `END` |

## Lobby screens

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `UI_DIRECTORY` | `ui` | game server | Where the [UI descriptions](lobby-screens.md) are read: `<family>.json` or `<game>.json` |
| `UI_HOOK` | | game server | An http(s) address of [your own program](lobby-screens.md#your-own-program) behind the pages, told what players choose |

## Mod sets

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `MODSET_MAX_BODY_BYTES` | `16384` | game server | What a set may weigh compressed |
| `MODSET_MAX_JSON_BYTES` | `65536` | game server | What a set may weigh inflated |
| `MODSET_CAPACITY` | `50000` | game server | Sets kept; past this the one read longest ago goes |
| `MODSET_TTL_DAYS` | `30` | game server | Days a set lives after its last read |
| `MODSET_FILE` | `data/modsets.bin` | game server | Where sets are saved, so a restart keeps the codes |
| `MODSET_SAVE_MINUTES` | `5` | game server | How often the sets are saved |
| `MODSET_PUTS_PER_MINUTE` | `10` | game server | Stores per address |
| `MODSET_GETS_PER_MINUTE` | `60` | game server | Fetches per address |
| `HTTP_TIMEOUT_SECONDS` | `10` | game server | Seconds a request has to arrive whole |

## Custom maps

How to turn them on is in [custom-maps.md](custom-maps.md).

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `CUSTOM_MAPS` | `false` | game server | `true` offers maps that players made. `false` changes nothing for any game |

## Limits

What these limits do is in [limits.md](limits.md).

| Setting | Default | Read by | Meaning |
|---|---|---|---|
| `CHAT_BURST`, `CHAT_PER_SECOND` | `5`, `1` | game server | Chat per connection: a burst, then the steady rate per second |
| `PARTY_BURST`, `PARTY_PER_SECOND` | `5`, `1` | game server | Party requests per connection |
| `DATA_BURST`, `DATA_PER_SECOND` | `480`, `240` | game server | `DATA` per connection, and UDP `STATE` per session |
| `RELAY_BURST`, `RELAY_PER_SECOND` | `600`, `300` | game server | Replaceable `RELAY` movement per connection; events are never limited by it |
| `RELAY_FLOOD_BURST`, `RELAY_FLOOD_PER_SECOND` | `4000`, `2000` | game server | Every `RELAY` frame per connection; past it frames are dropped and struck |
| `RELAY_BYTES_BURST`, `RELAY_BYTES_PER_SECOND` | `1048576`, `524288` | game server | `RELAY` payload bytes per connection, likewise |
| `MAX_RELAY_LENGTH` | `2048` | game server | Payload bytes of a relayed frame that is not a room packet (room packets: 0x600 after the kind) |
| `STATE_REPEATS` | `true` | game server | Repeat movement over UDP until it is [confirmed](protocol.md#repeated-movement), for clients that can |
| `STATE_COMPACT` | `true` | game server | Offer [short movement](protocol.md#short-movement), where each player names the ones that matter to it |
| `FAIRPLAY_AFK` | `false` | game server | Record an idle flag after two minutes of uninterrupted neutral summaries and accepted movement. No automatic removal. |
| `RELAY_AUTHORITY` | `log` | game server | Generic host-kind policy, `log`, `enforce` or `off`. Up Your Arsenal and Deadlocked always validate authority |
| `WRITE_LOW_WATER`, `WRITE_HIGH_WATER` | `65536`, `262144` | game server | A connection's outbound buffer: past high, it only gets the latest movement until under low |
| `RELAY_BACKLOG_BYTES` | `8388608` | game server | Relay bytes queued for a connection that does not read, past which it is closed |
| `DROP_LOG_SECONDS` | `5` | game server | Seconds between drop lines per session |
| `STATS_LOG_SECONDS` | `10` | game server | Seconds between each party's relay statistics line |
| `TIME_BURST`, `TIME_PER_SECOND` | `5`, `2` | game server | `TIME` per connection |
| `UI_BURST`, `UI_PER_SECOND` | `5`, `1` | game server | `UI` per connection |
| `STRIKE_BURST` | `20` | game server | Dropped packets a connection may run up before it is closed |
| `STRIKES_FORGIVEN_PER_SECOND` | `1` | game server | Strikes forgiven per second |
| `MAX_CONNECTIONS_PER_ADDRESS` | `8` hub, `16` game | both | Open connections per address, shared within one process. An explicit setting overrides both defaults |
| `HELLO_TIMEOUT_SECONDS` | `10` | both | Seconds a connection has to say hello (or register) |
| `UDP_TIMEOUT_SECONDS` | `15` | game server | Seconds without a valid datagram before a session's state goes back to TCP |
| `UDP_SOCKETS` | `1` | game server | Sockets that share the UDP port, each with an event loop of its own, at most one per processor. Only on Linux, which keeps every client on one of them. More than one [pays off](relay-load.md#several-udp-sockets) with about eight full rooms of 24 |
| `RESUME_SECONDS` | `120` | game server | Seconds a dropped player's slot waits for it |
| `PARTY_IDLE_SECONDS` | `5` | game server | Silence that counts as a drop, for clients that come back |
| `KEEP_ALIVE_IDLE_SECONDS` | `30` | game server | Silence after which a client that promised `TIME` (client bit 2) is dropped |
| `HOST_GRACE_SECONDS` | `15` | game server | Seconds a party waits for a dropped host before the next in line takes over |
| `LOAD_IDLE_SECONDS` | `120` | game server | The longest silence a `LOADING` may ask for |
| `MIN_CLIENT_PROTOCOL`, `MAX_CLIENT_PROTOCOL` | `0`, `65535` | game server | Inclusive relay versions. The negotiated game HELLO advertises both bounds |
| `QUICK_CHAT_MATCHES` | `3` | game server | Completed games required for free text on a new verified key |
| `MAX_GAMES_PER_IP` | `4` | game server | Concurrent hosted games per address |
| `MAX_BOTS` | `7` | game server | Bots one host may bring into its game, 0 for none |
| `SERVER_OWNER_KEY` | empty | game server | Public player root with local owner rights |
| `MODERATION_DIR` | `data/moderation` | game server | Private local policy, trust and audit storage |
| `APPEAL_URL` | empty | game server | HTTPS address displayed with a sanction |
| `ALLOW_MISSING_MOD_STATE` | `true` | both | Admit and log legacy clients that omit the mod state, including older launcher connections |

### Independent game servers

Set `MODE=standalone` or `MODE=private` before starting the game service. Neither starts a
hub, reads a registration pin, registers, sends heartbeats or subscribes to a hub directory.
Existing local identity records, key logins and guests still work. Publish the **TLS public key
SHA-256** printed at startup with the endpoint. The certificate and login key have different
fingerprints. Back up the server keys before moving the service.

For DNS, publish an SRV record such as `_openrac._tcp.example.org. 300 IN SRV 0 0 7770
game.example.org.` or `_openrac.example.org. 300 IN TXT "openrac=game.example.org:7770"`.
Set `LAN_ANNOUNCE=true` (default false) to advertise `_openrac._tcp.local`
on the game's multicast IPv4 interfaces. Allow UDP 5353 and the game
port through the LAN firewall. The server advertises the bound TCP port
and answers the launcher's scan with the local IPv4 address. These records are hints.
The launcher verifies the actual peer over TLS. A private server should share its address
directly. Hiding it from discovery provides no access control.

## Settings of one subject

These are described with their subject:

| Settings | Where |
|---|---|
| `IDENTITY_KEY`, `NAMES_ADMINS`, `NAMES_EXPORT`, `NAMES_IMPORT`, `NAMES_SNAPSHOT` | [Player keys](player-keys.md) |
| `HOME_ADDRESS`, `HOME_AUTHORITIES`, `HOME_LOCAL_ONLY`, `HOME_MAX_PLAYERS`, `HOME_MIRRORS` | [Social profiles](SOCIAL_HOMES.md) |
| `BAN_LIST_AUTHORITIES`, `OFFICIAL_HUB`, `OFFICIAL_DELETION_POLICIES` | [Ban lists](ban-lists.md) |
| `BAN_LISTS` | [In-game moderation](game-moderation.md) |
| `RESULT_FILE`, `RESULT_ISSUERS` | [Stats](stats.md) |
