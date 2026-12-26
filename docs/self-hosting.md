# Self-hosting

The server is open source, and anyone can run any part of it. Every setting named here is in
[configuration.md](configuration.md).

## Setups

- **One box for friends or a LAN party.** One process runs the hub and a game server:
  `./scripts/run_server.sh --mode all` (or `MODE=all` in a `.env`). The private [admin API](admin.md)
  binds loopback on 7180. Open TCP 7177, and TCP and UDP 7770. Players point their game at your
  address, port 7177. Accounts live in memory unless you set `DATABASE_URL`.
- **A whole network with Docker.** `docker compose up -d` runs PostgreSQL, the hub, API and a game server
  (see [Docker](#docker)). Set `DATABASE_PASSWORD`, `REGION`, `SERVER_NAME` and `REGION_HOST` in a
  `.env` first.
- **A game server on the official hub.** Run the game server alone (the default `MODE=region` and
  `HUB_ADDRESS`), with `REGION` set to your region's code (`US`, `DE`, see
  [region codes](configuration.md#region-codes)), `SERVER_NAME` to the name players see and
  `REGION_HOST` to your public address, plus `REGION_KEY` if the hub's operators gave you one. Open TCP and UDP 7770.
  Enable `ADMIN_ACTIONS=true` to follow the hub's policy. Publication requires an
  [eligible ban list and policy acknowledgement](ban-lists.md#official-hub-publication).
- **Your own hub with several game servers.** Run the hub (`./scripts/run_hub.sh`, with
  `DATABASE_URL` for lasting accounts and `REGION_KEY` to list only your servers), and point each game
  server's `HUB_ADDRESS` at it. Open TCP 7177 on the hub and 7770 (TCP and UDP) on each game server.

A game reaches a hub through the launcher's server setting (`OPENRAC_SERVER`, host and port).

## Upgrading a live hub

1. Drain games and pause website writes. Stop the regions, API and hub.
   Back up PostgreSQL, the service identities in `TLS_DIRECTORY`, the region
   moderation directories and result files. Keep the matching keys with the
   backup. In-memory accounts disappear when the hub stops.
2. Stage matching hub, API and game server builds. Check the existing database
   settings, [service pins and credentials](admin.md#separate-services),
   [website origin and proxy](configuration.md#administration) and
   [region name replicas](player-keys.md#replicas-and-archives). Official
   regions require a valid pin and a readable, writable index. Check the
   [game data requirement](configuration.md#hub-and-regions) before admitting clients.
3. Start the primary hub alone. Verify [Flyway history](database.md#upgrading-from-either-v69)
   and apply the [API grants](database.md#api-grants). Keep PostgreSQL running.
4. Start one private API on the same database. Check `GET /v1/health` over
   verified TLS. Restart the regions and check registration, name replication
   and staff permissions. With `MODE=all`, a single restart runs the migration
   and starts the local services. Check the grants before opening access.
5. Use the [updated launcher](player-keys.md#website-sign-in) and a game build
   with the [matching extension bits](protocol.md#rac3-packet-and-capability-table).
   Check one-use approval and key binding, roster visibility, voice mute
   updates, Quick Match and a signed result before reopening traffic.

## Certificates and identity

Private hosts can start with no certificate settings. Back up the `data/tls` directory and
restrict access to the service user. Each service creates `public/cert.pem` and `key.pem` on
first start and keeps its Ed25519 pair in `identity.pub` and `identity.pk8`. Never distribute
the private files. Compare the certificate fingerprint in the startup log with players over
a trusted channel on first use. A change blocks reconnects until the player verifies it and
removes the old pin. Keep the signing files when renewing a certificate.

For a public host, set `TLS_CERT` to the PEM chain and `TLS_KEY` to its PKCS#8 PEM key. Use a
DNS name on the certificate as `REGION_HOST`. In a separate region process connecting to a
self-signed hub, copy the hub's public certificate over a trusted channel and set `HUB_TLS_CERT`
to that copy. In `MODE=all` this happens in memory. Legacy clients expose passwords and tokens
on the network. Set `ALLOW_PLAIN=false` as soon as everyone has upgraded.

## Ports

| Port | Protocol | Service | Setting |
|---|---|---|---|
| 7180 | HTTPS | [the API the website calls](admin.md), loopback by default | `API_PORT` |
| 7177 | TCP | the hub | `HUB_PORT` |
| 7770 | TCP and UDP | a game server: lobbies, game data, UDP game state | `PORT` |
| 7771 | TCP | a game server's mod set store (HTTPS, legacy HTTP optional) | `HTTP_PORT` |

Both TCP and UDP must be open for a game server: game state uses UDP where it gets through, and
falls back to TCP where it does not (see [game-server.md](game-server.md#udp)).

## Jars

Building needs Gradle's toolchain, as in [development.md](development.md#build-and-run). Build the
one-jar services and run them with the scripts, from the repository root:

```sh
./gradlew :api:buildApiJar               # services/api/build/libs/openrac-api-1.0.0.jar
./gradlew :hub:buildHubJar               # services/hub/build/libs/openrac-hub-1.0.0.jar
./gradlew :server:buildServerJar         # services/server/build/libs/openrac-server-1.0.0.jar
./scripts/run_hub.sh                     # or ./scripts/run_hub.sh --hub-port 9177
./scripts/run_server.sh                  # or ./scripts/run_server.sh --port 9000
```

Each jar carries `.env.defaults`, so it also starts alone from any folder with `java -jar`. A
`.env.defaults` in the folder it starts from replaces the one inside, and a `.env` there overrides both.

The scripts run the jars with ZGC and compact object headers. How a service shuts down is in
[architecture.md](architecture.md#modes).

## Docker

The image holds all three services, built with the JDK and run on the JRE alone as a non-root user. Only
Docker is needed: no Java or Gradle on the host. Each release also publishes it as
`git.openrac.dev/openrac/server`, tagged with the version (`v1.2.0`) and `latest`, so `docker build` can be
skipped by pulling that instead.

### Docker Compose

`docker-compose.yml` runs a whole network on one machine: PostgreSQL, the hub, the API and one
registered game server. Follow [operator setup](admin.md#docker-compose) before using the API.
The published HTTPS port is private to this machine.

```sh
docker compose up -d                     # build and start: 7177 (hub), 7770 TCP and UDP, 7771 (game server)
docker compose logs -f                   # follow the logs
docker compose down                      # stop it (the volumes keep the accounts and mod sets)
```

Put a `.env` beside `docker-compose.yml` before the first start, with at least
`DATABASE_PASSWORD` (the PostgreSQL password, `openrac` otherwise) and, for players outside this
machine's network, `REGION_HOST` (the address they reach the game server on), `REGION` and
`SERVER_NAME`.
It also overrides `.env.defaults` inside the containers. Compose persists all service identities
and mounts the hub's public certificate read-only in the game server. Leave the default
`TLS_DIRECTORY` with these mounts. To use your own pair, bind-mount the certificate directory
read-only in both services and set `TLS_CERT` and `TLS_KEY` to their container paths.

Custom maps go into the folder `maps` beside `docker-compose.yml`, see [custom maps](custom-maps.md).

### One container per service

Without Compose, the default command runs `server.jar`:

```sh
docker build -t openrac-server .
docker run -d --name openrac-server -p 7770:7770/tcp -p 7770:7770/udp -p 7771:7771/tcp \
    -v openrac-modsets:/app/data openrac-server
docker run -d --name openrac-hub -p 7177:7177/tcp -v openrac-hub:/app/data openrac-server hub.jar
```

The `/app/data` volume keeps keys and any mod sets across rebuilds. To listen on another port, set `PORT` and
publish the same number on both sides (`-e PORT=9000 -p 9000:9000/tcp -p 9000:9000/udp`): a game
server tells the hub its port, so the two must match.
