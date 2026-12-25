# Game server

A game server (`services/server`) runs the lobbies and game rooms. It links players into parties and
forwards their traffic; the host's game is authoritative, and the server never reads the game data
it forwards. It registers with a hub (see [hub.md](hub.md)) and also serves
[lobby screens](lobby-screens.md) and [mod sets](mod-sets.md). The packets are in
[protocol.md](protocol.md).

## Sessions

A client says `HELLO` with its version, its display name and optionally its
[client bits](protocol.md#hello-client-bits) and [what it plays](protocol.md#hello-client-details).
A name or build with a control character closes the connection. The server answers `HELLO` with its session id, then
`UDP` with the UDP token, the port, the [feature bits](protocol.md#feature-bits) and a resume token.
Session ids start at 1. A player can then prove a hub login with `ACCOUNT TOKEN` (see
[accounts.md](accounts.md#proving-a-login-to-a-game-server)).

## Parties

A session belongs to one party at a time. Parties hold `MAX_PARTY_SIZE` (4) players, the host
included, or what `FAMILY_PARTY_SIZES` gives their family, up to 24 (Up Your Arsenal's and
Deadlocked's: 24, what OpenRAC's games hold; the discs' own limits were 8 and 10). A host may ask `CREATE` for fewer, never more, and never more than its own
game's width. Players are game slots: a console with two local players says so in its `CREATE`,
`JOIN` or `FIND` and fills two, so a full room is counted in players, not connections.

- `CREATE` makes the creator the host of a new party, answered with `INFO`. Match finding can fill
  it, and its code invites.
- `JOIN` enters a party by its 6-character code, in any case. It is refused with `PARTY_FULL`
  without room for the asker's players, `MATCH_STARTED` while its match runs, and `INCOMPATIBLE`
  when the asker [cannot play](#compatibility) with its host.
- `FIND` joins the oldest party of the asker's family with room, else hosts a new one with no
  description; answered with `INFO`.
- `LIST` names the parties of the requester's game family with room (members below the party size),
  oldest first, without the requester's own party, parties waiting for a dropped host, and parties
  that would refuse the requester (a running match, another protocol, a room wider than its game).
  Created and match-found parties both appear. One answer carries at most 32 parties
  (`MAX_LISTED_PARTIES`). `LIST` is allowed in or out of a party.
- `LEAVE` leaves. When the host leaves on purpose, the next in its `HOST_CHANGED` list follows at
  once (see [host handover](#host-handover)).
- `KICK`, from the host only: the member gets `KICKED`, the others `LEFT`. Its connection stays and
  its code still works, but `FIND` no longer puts it in that party. An id that is not a member's
  does nothing.

A party description is sanitised on the server: only printable ASCII (0x20 to 0x7E) is kept, the
ends are trimmed and it is cut to `MAX_DESCRIPTION_LENGTH` (48) characters.

### Joining

A join is atomic for the newcomer: it is added with its slot, gets `INFO` and `SLOTS` (its member
list), and only then do other members' relayed frames reach it and the others hear `JOINED` (with
its slot, for clients that read `SLOTS`) and `SLOTS`. Nothing a newcomer receives comes from a
member it does not know yet. Frames members sent before then are not delivered to it, since they
were sent to the party it had not joined.

### Match state

The host says where its match stands with `STATE`: `STAGING` (players gather; the default for a
party whose host never says) or `STARTED`. A started match takes nobody: `JOIN` is answered with
`MATCH_STARTED`, and `LIST` and `FIND` skip the party, because a newcomer changes the game's client
count mid-match. A host that can seat newcomers between rounds sends `STARTED` with the
`STATE_ADMITS_JOINS` flag, or `STAGING` again. While a match runs, a slot whose member leaves is
retired: no newcomer takes it until the host says `STAGING`, so a late frame from the leaver is never
taken for someone else's.

### Adverts

An advert is what a host lists its party with, beside the description: game settings a lobby
shows, opaque to the server, at most `MAX_ADVERT_LENGTH` (512) bytes. A party starts with none
(length 0). The host replaces it with `ADVERT`, and `LIST` returns it to clients that ask for
adverts (flag bit 0).

### Slots

A client that sets client bit 1 gets `SLOTS` after `INFO` and whenever a member joins or leaves. A
member keeps its slot while it is in the party; a newcomer takes the lowest free one below the
room's size that is not retired, and the host starts at 0.

## Game families

Each party belongs to its host's game family: the game's `openrac_api.world_family`, such as
`rac1-60-1` (Ratchet & Clank 1, PAL and NTSC alike), `rac3-60-1` (Up Your Arsenal, PAL and NTSC-U
alike; its games from before that name ask for `rac3-pal-1` or `rac3-ntsc-1`), `rac4-60-1`
(Deadlocked, both discs alike) or `rac2-pal-1` (each
Going Commando disc is its own for now). `CREATE`, `FIND`, `LIST` and `JOIN` end with the asker's family, after their other
fields, so shipped clients, which stop before it, still work: a request without one counts as
`rac1-60-1` (`DEFAULT_FAMILY`), since every client from before families is a Ratchet & Clank 1 game.
A family is up to 32 characters of printable ASCII without spaces; anything else closes the
connection.

`LIST` and `FIND` see only the asker's family. A `JOIN` by code into another family's party is
refused: with `OTHER_GAME` and the party's family when the client named its own, so the game can
say which game it is for, and with `PARTY_NOT_FOUND` when it did not, as an older client knows no
other reason.

## Routing

- **`DATA`**: from a member, the server sends it to the host and ignores the target. From the host,
  target 0 sends it to every other member, and a session id sends it to that member only.
- **`RELAY`**: any member may send to any other. Target 0 sends it to every other member, a session
  id to that member only. It is for games whose players all talk to each other (the game
  rooms of Up Your Arsenal and Deadlocked) and uses [TCP delivery](#relay-delivery).
- **`RELAY_STATE`** uses the same peers, target, sender validation and relay limits.
  Only negotiated channel 9 movement can take this path. Each leg switches
  independently between authenticated UDP and the TCP relay queue.
- **`CHAT` and `CHAT2`** use the connection's session id. Party text reaches legacy
  clients through CHAT. The [chat extension](protocol.md#text-chat-and-player-cards)
  also routes lobby and team lines, publishes validated seats and projects each
  player's card according to their privacy setting.
- **`TIME`** lets each game stamp its data against one clock: from its send time, the echo and the
  server's time, a client estimates the round trip and its offset to the server's clock.

## Relay delivery

The server stamps each relayed frame with its sender's id, keeps one sender's reliable frames in order to
each receiver and never sends them outside the party. Up Your Arsenal and Deadlocked
validate relay payloads ([one](protocol.md#relay-payloads), [the other](deadlocked.md#relay-payloads)) against membership and ownership before
delivery. Movement may be replaced. Other messages are reliable.

- **Rates.** Only replaceable frames are dropped over the sender's relay rate. Reliable ones are
  limited only against floods no game reaches ([limits.md](limits.md#relayed-frames)).
- **Slow receivers.** A receiver whose connection stops taking writes (a map load, a stalled
  socket) gets replaceable state held for it: the last 16 movement samples per local player, as each
  has input of its own, and the newest player command. All players share 256 samples, but each keeps
  at least 4: with 24 players that is the last 0.7 s. Older ones are dropped as replaced. Reliable frames still go out, each after the held state of
  its own sender, so no sender's order changes. When the receiver reads again the held state follows,
  in the order it came. A receiver that lets `RELAY_BACKLOG_BYTES` pile up is closed.
- **Authority.** Kinds only a host sends (room state, the wide settings and match end) are counted
  and logged when a member sends them, or dropped with `RELAY_AUTHORITY=enforce`.
  Up Your Arsenal and Deadlocked also enforce publisher authority at the party regardless of that setting.

## Compatibility

A client that ends `HELLO` with [its details](protocol.md#hello-client-details) is matched against
the host of the party it asks for: a different relay protocol, or a room with more slots than its
game shows, is refused with `INCOMPATIBLE` and what differs. A client that says nothing is protocol
0, so older clients keep playing with each other, and not with newer builds that relay differently.
The PAL and NTSC-U discs of Up Your Arsenal share one family, as those of Deadlocked do, and say how
many players the build holds. An older build that says 8 or 16 makes rooms of that size and is kept
out of wider ones, and one that says nothing counts as the disc's own 8 or 10. Each party's family,
size and the protocol, disc and build
of each member are logged at create and join.

## Statistics

Every session counts the relayed frames and bytes it sent and was sent, the frames dropped on its
way by reason (`rate`, `flood`, `size`, `authority`, `outside` a party, `away`, `replaced` for a
slow receiver, `closed`), and the deepest queue it had. Every `STATS_LOG_SECONDS` (10) each party
that relayed anything logs one line with its totals since the last, then one line per member that
lost frames. Each drop is also logged as it happens, one line per `DROP_LOG_SECONDS` (5) per session
with the sender, receiver, party, kind, channel and size, and the drops held back since the last
line. The [admin API](admin.md) also exposes lifetime counters, independent of log resets.
A registered region reports without sharing chat text or voice frames. Only the active hub link
on an opted-in server can close a room, kick a player, drain or install policy. Draining refuses
room creation, including the hosting branch of FIND. Existing rooms may still accept joins.

## Resuming

A client that can come back says so with client bit 0 in `HELLO`. Its connection dropping is then
no leaving: the others get `RESUME` with 0, and the session waits for `RESUME_SECONDS` (120),
keeping its id, its slot and its place in the party. On a new connection the client says `HELLO`,
then `RESUME`: refused with `RESUME_REFUSED`, or answered as if greeted again (`HELLO` with the old
id, `UDP`, `INFO`), the others told with `RESUME` 1. UDP is bound again from nothing.

A broken connection loses what was on its way. When the client can
[repeat](protocol.md#repeated-movement), both ends count the RELAY packets and send the lost ones
again after the resume. The server also sends what came while the client was away. Movement, shots
and the like are left out, as nobody needs them later. A session keeps at most 128 KB and 120
seconds of packets (`ReplayLog`), where each counts 64 bytes besides its payload.

In a party, a client that can come back and has been silent for `PARTY_IDLE_SECONDS` (5) on both
TCP and UDP is closed, since a machine that dies closes nothing. A client without that bit leaves
when its connection goes, as ever.

A client that sets client bit 2 promises `TIME` every few seconds: silent for
`KEEP_ALIVE_IDLE_SECONDS` (30, long enough for a map load), it is closed and leaves its party as on
a disconnect (a host's party then goes on as a host's leaving decides).

Any packet counts as hearing from a client. One that cannot keep talking through a load says
`LOADING` with the seconds it may be silent (at most `LOAD_IDLE_SECONDS`, 120); until then neither
silence rule applies to it, and `LOADING` 0 ends the window early.

## Game data disagreement

When a majority disagrees with the host, the server sends every member ERROR 18
(GAME_DATA) with the same message before PARTY END. It creates a pending integrity
review for the host's verified player key. The server is the author, with observer
zero and no player evidence. A full or unavailable queue leaves an audit entry.
A tie also stops the game but does not identify an outlier. A single non-host
outlier still gets an individual message and leaves the match.

## Host handover

The host changes only when it leaves, stays away past the grace below or declines. A connected host
keeps the role, however unsteady its movement is.

The host sends `HOST_CHANGED` with the members that may follow it, the first choice first,
replacing its last list (decline byte 0). A new host that cannot take over says so with decline
byte 1, and the next one is asked.

A host that leaves on purpose, or whose connection drops without client bit 0, is followed at once:
everyone hears `HOST_CHANGED`, then `LEFT` with the old host's id and `SLOTS`.

A host's connection dropping makes the party wait for `HOST_GRACE_SECONDS` (15): it can come back
as above, nobody can join or find the party meanwhile, and nothing is forwarded to it. Then the first
of the host's last `HOST_CHANGED` list who is there hosts, everyone is told with `HOST_CHANGED` (the
epoch grows by one at each change), and the old host stays as a member whose slot waits out the
rest of its time: if it comes back, `INFO` tells it the host and epoch of the party it finds. A host
that leaves on purpose is followed at once. When nobody on the host's list can follow, a party of
a family in `HOST_ELECTION_FAMILIES` (the online games', which can host again) goes to the
member in the lowest slot that is connected, not declining and not joining, the same choice on
every console. A party of another family whose host named nobody, or with nobody left to follow,
ends with `END`.

## UDP

UDP is optional. Connecting, parties, text chat, the clock, errors and reliable game events use TCP.
[RAC3 movement](protocol.md#rac3-movement-over-secure-udp) shares the secure datagram service
with voice. Both directions must pass probes. Proof expires after two seconds, even if BIND
still works. A blocked player sends and receives movement over the TCP relay.
[Repeats](protocol.md#repeated-movement) bring back what a lost datagram carried. The statistics line
counts the samples that came again (`repeats`) and those a later datagram brought (`repaired`).

On Linux several sockets can share the port (`UDP_SOCKETS`), and the system keeps each client's address on one of
them. So the players of a room can be read by different event loops, and what they share has a lock.

Movement keeps a player present. Probes and BIND do not, as the game's network thread sends them
even while the game hangs. Loading players announce it, and send `TIME`.

The following [legacy datagrams](protocol.md#datagrams) serve games using host-routed
`DATA`. A blocked client of that service keeps sending and receiving TCP `DATA`.

- **Token.** After answering `HELLO`, the server sends `UDP`: a random 64-bit token for the session
  and the port it takes datagrams on (the TCP port).
- **Binding.** Any valid datagram (the right session id and token) binds its sender's address to the
  session, and a later one from a new address rebinds it, as NAT may move the port. A client sends
  `BIND` every few seconds to keep its NAT mapping open; the server runs no timers for it.
- **Routing.** `STATE` follows the `DATA` rules. Each recipient gets it by UDP once bound, otherwise
  as a TCP `DATA` packet from the sender. A session the server has heard no valid datagram from for
  `UDP_TIMEOUT_SECONDS` (15) gets state over TCP again until its next datagram.
- **Drops.** A datagram over 1,200 bytes, cut short, of an unknown kind, or naming an unknown session
  or the wrong token is dropped without an answer.

## Limits

Rates, strikes and connection limits are in [limits.md](limits.md#the-game-server).
