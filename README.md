# OpenRAC Server

[![CI](https://github.com/OpenRAC/Server/actions/workflows/ci.yml/badge.svg)](https://github.com/OpenRAC/Server/actions/workflows/ci.yml)
[![Release](https://github.com/OpenRAC/Server/actions/workflows/release.yml/badge.svg)](https://github.com/OpenRAC/Server/actions/workflows/release.yml)

The hub (`hub.openrac.dev` on port 7177) keeps accounts, signed player profiles
and match results. It lists game servers by region. A game server runs the public lobby, parties, voice and moderation. The game
host simulates the match. The server checks relay envelopes, seats and admission rules.

Ratchet & Clank 3 uses the same online service for PAL and NTSC-U. It negotiates each
extension with the server, so older clients can still use the basic party protocol.
See [architecture](docs/architecture.md) for the connection sequence.

## Modules

| Module | Path | Contents |
|---|---|---|
| `:common` | `services/common` | Packet ids and opcodes, buffers, packets, codecs and the pipeline, limits and the clock, shared by every service and the clients |
| `:hub` | `services/hub` | The hub: the game server list it keeps in step, accounts and sessions (PostgreSQL or memory), stats, the schema migrations |
| `:api` | `services/api` | The HTTPS admin page, private JSON API, host role commands and optional metrics |
| `:server` | `services/server` | A game server: sessions, parties, the packet handler, lobby screens, the mod set store and its link to the hub |

## Quick start

Use Java 25. From this directory, build the executable jar and run the game server,
account hub and administration service on loopback.

```sh
./gradlew --max-workers=6 :server:buildServerJar
java -Dio.netty.bootstrap.extensions=serviceload \
  -jar services/server/build/libs/openrac-server-1.0.0.jar \
  --mode all --host 127.0.0.1 --allow-plain false --lobby-rooms Cities,Siege,CTF
```

Connect to the hub on `127.0.0.1:7177` to register or sign in. The game uses TCP and UDP
on 7770. Verify the generated TLS certificate on first use. A client that negotiates rooms
enters the lobby with its first player card. Omit `--lobby-rooms` for the fourteen default rooms.
The local admin page opens on [7772](https://127.0.0.1:7772/admin/). The mod store uses 7771.

Accounts and reports use memory until you configure [PostgreSQL](docs/database.md).
Keep the working directory private. Regional keys and local moderation policy persist there.
The build stages `.env.defaults` beside the jar for the RAC3 menu checker's `--server-jar` option.
Run `./gradlew --max-workers=6 test` to exercise all four modules.

Or with only Docker installed, a whole network on one machine (PostgreSQL, the hub and one game
server):

```sh
docker compose up -d                       # 7177 (hub), 7770 TCP and UDP, 7771 (game server)
```

Set `DATABASE_PASSWORD` in a `.env` first. The other setups, the jars and the ports are in
[docs/self-hosting.md](docs/self-hosting.md).

## Open the admin page

From the repository root run `./gradlew --max-workers=4 :api:runAdmin`. This starts the combined
server, keeps the page on loopback and moves the mod-set store to TCP 7772. Register a player
account on that hub. In another terminal on the same machine, run
`./scripts/admin.sh grant account-name owner` with your account name. Open
[the local page](https://127.0.0.1:7771/admin/), verify the certificate, sign in and set up your
authenticator. Save the recovery codes offline. Accounts and grants in memory last until restart.

An existing `--mode all` setup that uses 7771 for mod sets puts the page on 7772 automatically.
Check the startup message for the actual URL. Local access needs no open firewall port.
See [owner setup](docs/admin.md) for certificate trust, remote access, Compose and metrics.

## Documentation

| Document | What it covers |
|---|---|
| [Administration](docs/admin.md) | First owner, the web page, TLS, roles, moderation and Prometheus |
| [Relay measurements](docs/relay-load.md) | Local bots, voice bandwidth and the two-client delay trial |
| [Architecture](docs/architecture.md) | The hub, game servers and clients, and how a player gets into a game |
| [Protocol](docs/protocol.md) | Framing, every packet and opcode with its fields, datagrams, feature bits, error reasons |
| [Hub](docs/hub.md) | Registration, heartbeats, the server list, the addresses players are given |
| [Game server](docs/game-server.md) | Parties, game families, routing, adverts, resuming, host handover, UDP |
| [Lobby rooms](docs/lobby.md) | Room selection, private messages, voice, invitations and reconnects |
| [In-game moderation](docs/game-moderation.md) | Game permissions, admissions, reports and appeals |
| [Social profiles](docs/SOCIAL_HOMES.md) | Contacts, signed invitations, presence, clans and recovery |
| [Accounts](docs/accounts.md) | Logins, session tokens, proving a login to a game server, login limits |
| [Stats](docs/stats.md) | Game results, totals, the game's own ladders and career bytes |
| [Lobby screens](docs/lobby-screens.md) | UI descriptions: how a host customises a game's multiplayer menus |
| [Mod sets](docs/mod-sets.md) | The HTTP side-port that stores the launcher's mod sets behind short codes |
| [Limits](docs/limits.md) | Rates, strikes and connection limits on the game server and the hub |
| [Database](docs/database.md) | PostgreSQL, Flyway migrations, the schema, the in-memory mode |
| [Configuration](docs/configuration.md) | Every setting in `.env.defaults`, with its default and meaning |
| [Self-hosting](docs/self-hosting.md) | The four setups, Docker, jars, ports to open |
| [Development](docs/development.md) | Building, testing, the checks, CI and releases, the source layout, adding a packet |
| [Coding conventions](docs/CODING_CONVENTIONS.md) | The rules every change follows |

The index with reading paths is [docs/README.md](docs/README.md).

## Acknowledgements

The protocol work drew on the Horizon Private Server project
(https://github.com/Horizon-Private-Server/horizon-server), read for reference only. No code was
taken from it.

## License

GNU Affero General Public License v3.0; see [LICENSE](LICENSE).
