# Architecture

A network consists of clients (the games), a hub, game servers and, for the website, an API.

- **The hub** (`:hub`, default port 7177, TCP) keeps the accounts and stats and lists the game
  servers that registered with it. It owns the database schema. See
  [hub.md](hub.md), [accounts.md](accounts.md) and [stats.md](stats.md).
- **The [API](admin.md)** (`:api`, HTTPS 7180) is what the website calls, for its players and for
  staff. It answers JSON and serves no pages. It authenticates each request, reads accounts, writes
  moderation and telemetry, and connects to the hub over a pinned or CA-verified TLS channel. The
  hub verifies the API's Ed25519 proof. Game servers never connect to the API.
- **A game server** (`:server`, default port 7770, TCP and UDP) runs the lobbies and game rooms:
  parties, adverts, relays. It forwards opaque game data and checks supported relay messages
  against the room, sender and game rules. The host's game remains authoritative for play.
  See [game-server.md](game-server.md).
- **A client** is a game running on OpenRAC. It reaches a hub through the launcher's server setting
  (`OPENRAC_SERVER`, host and port), by default `hub.openrac.dev:7177`.

This follows the online games' own split: an authentication server with a list of lobby servers,
then the lobby and the games of the one chosen. The login of Up Your Arsenal and
Deadlocked maps onto the hub's accounts, and their city select onto the list (one city per listed server, named by its region).

```mermaid
flowchart LR
    subgraph Clients
        C1[Game]
        C2[Game]
    end

    H[Hub<br/>TLS 7177]
    DB[(PostgreSQL<br/>optional)]
    S1[Game server<br/>TLS and UDP 7770<br/>HTTPS 7771]
    S2[Game server<br/>region B]

    C1 -- "HELLO, ACCOUNT LOGIN,<br/>REGIONS or SERVERS WATCH, STATS" --> H
    C1 -- "HELLO, ACCOUNT TOKEN,<br/>PARTY, DATA, RELAY, UI" --> S1
    C2 --> S1
    S1 -- "REGISTER, HUB STATUS,<br/>HUB VERIFY, HUB RESULT" --> H
    S2 --> H
    Browser --> Site[Website]
    Site -- "HTTPS + bearer" --> API[API<br/>HTTPS 7180]
    API -- "TLS, signed ADMIN" --> H
    API --- DB
    H --- DB
```

## Connection flow

Each TCP link starts with [TLS 1.3](protocol.md#transport). Only legacy clients can opt out
when the listener allows clear text. UDP is unchanged.

1. **A game server registers.** It authenticates `HUB_ADDRESS` and sends `REGISTER`. The hub answers
   `HUB REGISTERED` with the server's id, or an `ERROR` and closes.
2. **It keeps in step.** It sends `HUB STATUS` every `REGION_REPORT_SECONDS` with its player and
   party counts, and `HUB CLOSING` when it shuts down.
3. **A player reaches the hub.** Its client says `HELLO`, then `ACCOUNT LOGIN`. It asks `REGIONS`
   for a snapshot of the list, or `SERVERS WATCH` for every server and then each change.
4. **It picks a game server** and connects there: `HELLO` as before, then `ACCOUNT TOKEN` with its
   session token. The game server asks the hub (`HUB VERIFY`) and answers `ACCOUNT LOGGED_IN` or
   `SESSION_INVALID`. A player that sends no token plays under its `HELLO` name, as before accounts.
5. **It plays.** It creates, finds or joins a party, and the game server forwards `DATA`, `RELAY`
   and UDP `STATE` between the members. When a game ends, the server sends `HUB RESULT` with the
   scoreboard.

The details of each step are in [hub.md](hub.md), [accounts.md](accounts.md) and
[game-server.md](game-server.md); the packets are in [protocol.md](protocol.md).

## How a service is built

Every module has the same shape, described with its class roles in
[CODING_CONVENTIONS.md](CODING_CONVENTIONS.md#architecture). In short, what arrives is parsed by a
class of its own, a controller decides, and a Dao is the only thing that talks to the database:

```mermaid
flowchart LR
    P[Packet] --> IP["Incoming*Packet"] --> C["*Controller"]
    R[HTTP request] --> RT[Route table] --> AC["*Controller"] --> S["*Service"]
    C --> D["*Dao"]
    S --> D
    W["*Worker"] --> C
    D --> DB[(PostgreSQL<br/>or memory)]
```

`:common` is what the services share: the wire protocol, the database access, the ban lists, signing
keys and the logger. It depends on no service.

### Packets

Each service keeps its network code in the same shape (see [protocol.md](protocol.md) for the wire):

- **`:common`** holds `Packets`, `Opcodes`, the buffers, the outgoing packets
  (`net/packets/out/`) and `RoutedPacket<C>`, the base of every packet a service receives. It
  says whether the packet is `strict` (the connection must have said hello or registered first) and
  which per-connection rate limit it draws from, and its `handle(connection, payload)` does the work.
- **A `PacketRouter`** per service (`com.openrac.server.net.packets`, `com.openrac.hub.net.packets`)
  maps each `Packets` value the service takes to its `Incoming<Name>Packet`, registered in one
  static block. A game server has two maps: players' connections and the link to the hub.
  A packet with no entry is not taken, and the sender is closed.
- **One class per packet**, under `game/in/` and `hub/in/` on a game server and `in/` on the hub.
  The opcodes of a packet are switched inside its class, one private method each. It reads the
  payload and calls a controller.
- **The Netty handler** (`GamePacketHandler`, `HubPacketHandler`) is thin: it decodes, looks the
  packet up, refuses a strict packet before login, applies the rate limit, and calls `handle`.
  It also admits and cleans up the connection. Per-connection state lives in the service's
  `Connection`, which the packets read and change.

### HTTP requests

The API keeps every operation in one route table:

- **A `*Controller`** declares its resource's routes: method and path, who may call it, the
  permission staff need and the name the audit gives it.
- **The router** finds the route, authenticates the caller, checks the permission and runs the
  controller's handler inside one database transaction. It masks personal data in what staff read and
  records every change in the audit, so no controller repeats either.
- **A `*Service`** does the work with Daos and knows nothing of HTTP. Bodies arrive as `*Request`
  records and leave as `*Response` records.

[development.md](development.md#adding-an-api-route) shows how to add one.

## Modes

`MODE` picks a game server's role:

| Mode | Runs |
| --- | --- |
| `region` (default) | lobbies and game rooms, registered with the hub at `HUB_ADDRESS` (`hub.openrac.dev:7177`) |
| `standalone` | game only, no hub registration or heartbeat |
| `private` | standalone, hidden from automatic discovery, still reachable by typed address |
| `api` | the [API](admin.md) only, connected to `HUB_ADDRESS` |
| `all` | the same as region, plus the API and a hub on `HUB_PORT` (7177) in the same process, which the server registers with over loopback: one box for a LAN party or a group of friends |

The hub alone runs from its own jar (`./scripts/run_hub.sh`, or `hub.jar` in the image). Ctrl+C
(or SIGTERM) closes the ports and shuts the event loops down. A game server tells its hub it is
closing first, so players stop being sent to it.
