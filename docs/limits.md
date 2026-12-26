# Limits

The configurable limits below have settings in `.env.defaults`; see [configuration.md](configuration.md#limits).
The mod set store has its own, in [mod-sets.md](mod-sets.md#rules). Account login limits are in
[accounts.md](accounts.md#limits).

## TCP admission

All three listeners share a pool of `MAX_HANDSHAKES` (128) slots in one process. A new connection
takes a slot before the first byte. The server closes it if TLS has not finished within five seconds
of acceptance. Partial input never extends the deadline. A completed handshake, admission of a legacy
client or closure releases the slot. With no free slot the server closes new connections immediately.
Pending connections count toward `MAX_CONNECTIONS_PER_ADDRESS`. The hub defaults to 8
and the game server to 16 so a household or LAN party can reconnect while old
connections still count. In combined mode the listeners count the same open connections.
The hello and HTTP timers run from acceptance too. A hub or game connection over
the address limit receives packet 4 (ERROR), reason 24 (ADDRESS_LIMIT), with no payload
before the channel closes. The listener waits for a successful TLS handshake or an
allowed legacy prefix before writing the frame. The refused connection cannot route
requests and does not consume an address slot.

A 24-player party can span many addresses. For a LAN sharing one public address, size
`MAX_CONNECTIONS_PER_ADDRESS` for simultaneous consoles, open hub connections,
map downloads and reconnects. The defaults cannot admit 24 separate game connections
from one address.

## The game server

Each connection has a rate per packet kind: a short burst, then a steady rate.

| Kind | Burst | Per second | Settings |
|---|---|---|---|
| CHAT, CHAT2 and WHISPER together | 5 | 1 | `CHAT_BURST`, `CHAT_PER_SECOND` |
| CARD | 1 | 0.5 | Per connection |
| Ordinary party requests, game account login and INVITE | 5 | 1 | `PARTY_BURST`, `PARTY_PER_SECOND` |
| LIST2, RESERVED, CHANNEL2, ACTION and GAME_ADMIN | 5 | 1 | Separate bucket using the same party settings |
| ROOMS | 32 | 12 | Includes block updates and host probes |
| PING | 12 | 6 | Per connection |
| REPORT | 48 | 25 | Includes state samples. Manual cases and relay complaints also consume a control credit |
| Game data (`DATA`) | 480 | 240 | `DATA_BURST`, `DATA_PER_SECOND` |
| Relayed movement (`RELAY`, [replaceable](protocol.md#relay-payloads)) | 600 | 300 | `RELAY_BURST`, `RELAY_PER_SECOND` |
| Clock requests (`TIME`) | 5 | 2 | `TIME_BURST`, `TIME_PER_SECOND` |
| Lobby screen requests (`UI`) | 5 | 1 | `UI_BURST`, `UI_PER_SECOND` |
| Custom maps (`MAPS`) | 10 | 3 | Room map and progress |

[Room switches, invitations and probes](lobby.md) have additional session limits.
All join paths share a 750 ms interval for a verified identity. A lobby holds
64 connections. A game can have up to 24 seats. Reports allow 20 receipts
and up to 60 one-second observations. See [moderation](game-moderation.md).

A packet over its rate is dropped and counts as a strike. A connection may run up `STRIKE_BURST`
(20) strikes, forgiven at `STRIKES_FORGIVEN_PER_SECOND` (1); one that keeps flooding is closed.

### Relayed frames

Up Your Arsenal's channel 9 sends about 15 whole frames a second per local player,
or up to 60 samples with parts. Two local players can send 120 samples a second from
one console, plus events and objects. The movement budget applies to the sending
session regardless of the number of recipients.

One session shares these budgets across RELAY and both carriers of RELAY_STATE.
Authenticated UDP never adds strikes. A movement datagram has room for 1150 bytes
of typed relay data within 1200 bytes. The server answers at most one authenticated
probe per 100 ms on a bound endpoint.

- **Movement** (replaceable frames) over `RELAY_BURST` (600) and `RELAY_PER_SECOND` (300) is
  dropped and counted, never struck: the sender's next frame replaces it anyway.
- **Events, objects and frames without a kind** are never dropped by that rate.
- **Copies of events** beside the movement: 200, then 100 per second. A refused copy is no loss, as the
  event itself comes over TCP.
- **Late repeats**: a receiver gets 64 KiB, then 160 KiB per second of repeats older than 160 ms, from all
  senders together, and none while its line is [crowded](protocol.md#repeated-movement).
- **A campaign's messages** have [limits of their own](deadlocked.md#campaign-together), by channel.
- **Every frame** draws from flood limits no game reaches: `RELAY_FLOOD_BURST` (4,000) and
  `RELAY_FLOOD_PER_SECOND` (2,000) frames, `RELAY_BYTES_BURST` (1 MiB) and `RELAY_BYTES_PER_SECOND`
  (512 KiB) of payload. Past them the frame is dropped and TCP senders also get a strike.
- **Size**: a room packet may carry 0x600 bytes after its kind, any other frame
  `MAX_RELAY_LENGTH` (2,048) bytes. A larger one is dropped, never struck.
- **Host kinds** from a member are counted and logged (`RELAY_AUTHORITY=log`), dropped with
  `enforce`, or skipped by the generic check with `off`. The two online games independently check
  [all relay kinds](protocol.md#relay-payloads) before delivery.
- **Slow receivers**: a connection whose outbound buffer passes `WRITE_HIGH_WATER` (256 KiB) gets
  only the last 16 movement samples per local player, and 256 of all together, until it is under `WRITE_LOW_WATER` (64 KiB) again; past
  `RELAY_BACKLOG_BYTES` (8 MiB) queued, it is closed.
- **Kept for a resume**: the frames a broken connection may lose, per receiver at most 120 seconds and 16 KiB for
  each player in its party, or for eight in a smaller one. Each counts 64 bytes on top of its payload, so tiny frames cannot pile up. The oldest go
  first.

Every drop is counted per session and logged, one line per `DROP_LOG_SECONDS` (5) per session with
the drops held back since the last; see [game-server.md](game-server.md#statistics).

Plain and authenticated UDP `STATE` share a per-session datagram budget at the `DATA` rate
(480 initially, then 240 per second). One bundle costs one datagram, even when every sample
is a repeat. Only new samples draw on the relay frame budgets above. Probes have their own
interval. An excess datagram is dropped without a strike.

The hub and game close connections that have not said hello within
`HELLO_TIMEOUT_SECONDS` (10). [Password lockouts](game-moderation.md#authority-and-admission)
apply across room and server joins, including reconnects.

### Map downloads

[Custom maps](custom-maps.md) are downloaded over connections of their own, which count toward
`MAX_CONNECTIONS_PER_ADDRESS`.

- **At once**: 8 in all, 4 per address (an IPv6 /64 is one), 1 per player. Over it a download
  is told to come back later. A player's new download ends its old one.
- **Rate**: all downloads share 4 MiB per second, in turns of 32 KiB.
- **Per player**: 96 MiB, then 32 MiB more every 10 minutes.
- **Slow players**: the server queues at most `WRITE_HIGH_WATER` for one download. One that takes less
  than about 10 KiB a second for 30 to 40 seconds, or runs for 10 minutes, is closed. The game goes on
  from where it was.
- **Files**: 64 maps of up to 32 MiB each. Together they take at most 256 MiB of
  memory, or a quarter of what Java may use if that is less.
- **From openrac.dev/mods**: a look every 10 minutes, 16 MiB for the list, 2 minutes for one file, and
  at most half of the memory above.

## The hub

The [social write and backup budgets](SOCIAL_HOMES.md#request-budgets) apply across
connections. The hub measures the five-second invitation interval with its monotonic
clock. Only a committed transaction spends the slot. Restarting the process clears
the interval. Signed request times and expiry dates use the civil clock.

A client gets 10 requests
in a burst, then 2 a second (`HUB_REQUEST_BURST`, `HUB_REQUEST_PER_SECOND`); once logged in, 40 in a
burst, then 10 a second (`HUB_ACCOUNT_REQUEST_BURST`, `HUB_ACCOUNT_REQUEST_PER_SECOND`), as the game
asks for its ladders, career and account info right after login. A request past them is answered
with `ERROR TRY_LATER`, never dropped silently. Game servers are not rate limited, but a
registration must come first and only once.
