# Protocol

The wire format shared by clients, the hub and game servers. The definitions live in
`services/common`: `Packets` (packet ids), `Opcodes` (opcodes and error reasons), `Datagrams`
(UDP kinds), `NetworkConstants` (frame and field sizes) and `CapabilityConstants` (feature bits,
client bits and extension bits). Limits of one subject sit in that subject's constants class, such
as `MenuConstants`. What each request does is described in the topic files linked from each section.

## Append-only

A packet id is the ordinal of its `Packets` constant, and an opcode or error reason the ordinal of
its corresponding enum constant. Game packet 26 is the `ROOMS` alias for the service id `ADMIN`. Values are only ever appended, never reordered or removed, so shipped
clients keep working. Both ends close the connection on a packet or opcode they do not know, so a
server announces the requests it takes with [feature bits](#feature-bits), and a client announces
what it reads with [client bits](#hello-client-bits).

## Transport

Start TLS 1.3 on the existing hub, game and mod-set TCP ports. A listener peeks at the first two
bytes (`16 03` in hex), including across separate reads. The full ClientHello goes to Netty's
`SslHandler`. Failure closes the link. A different prefix reaches the legacy decoder only with
`ALLOW_PLAIN=true`. Otherwise the listener sends an unframed ASCII refusal beginning
`TLS 1.3 required` (HTTP 426 on the mod-set port) and closes.

Packet framing, HTTP requests and UDP datagrams are unchanged. The game queues frames by tick
and sends them together with Nagle disabled. A large tick can span multiple TLS records. The
current list carries no transport flags. Clients default to TLS and never retry a failed TLS
connection in clear text. The game server authenticates the hub before sending `REGISTER`.

The certificate pin is SHA-256 of the DER leaf. Each service also has a separate Ed25519 key
for [login challenges](#account-opcodes). Its fingerprint is SHA-256 of the DER SubjectPublicKeyInfo
in `identity.pub`. Both fingerprints use lower-case hex. Challenges carry the raw Ed25519 public
key in hex. They follow feature negotiation in a separate `ACCOUNT` frame.

## Framing

Every packet is a frame: a 4-byte big-endian length, then the packet id byte, then an opcode byte
for packets that have one, then the payload. Frames are at most 65,536 bytes, length included.
Integers are big-endian; a string is a 2-byte length then UTF-8 bytes (-1 for empty).

The first packet is `HELLO`, a service’s `REGISTER` or `ADMIN BEGIN` to the hub, or a launcher’s TLS `STATUS`
request to a game server. Anything malformed,
unknown or oversized closes the connection. Names and versions are 1 to 32 characters, chat
messages 1 to 128 encoded bytes.

## Packets

| Id | Packet | Direction | Payload |
|---|---|---|---|
| 0 | `HELLO` | client → server or hub | version string, display name string, then the [client bits](#hello-client-bits) byte, optional, then [what the client plays](#hello-client-details), optional |
| | | server or hub → client | session id i32, then the [five-byte version range](#game-administration) only on negotiated game links |
| 1 | `PARTY` | both | opcode byte, then as [below](#party-opcodes) |
| 2 | `CHAT` | client → server | message string |
| | | server → members | sender id int, message string |
| 3 | `DATA` | client → server | target id int, opaque bytes to the end of the frame |
| | | server → client | sender id int, opaque bytes |
| 4 | `ERROR` | server or hub → client, hub → game server | reason byte ([reasons](#error-reasons)) |
| 5 | `TIME` | client → server or hub | client time i64 in ms, or −1 and the game challenge |
| | | server or hub → client | the client time echoed, server time i64 in ms, optional [challenge and score samples](#room-policy-and-moderation) |
| 6 | `UDP` | server or hub → client | UDP token long, UDP port int, [feature bits](#feature-bits) byte, resume token long, optional [policy hash string](#launcher-discovery-version-1), on a resume with [repeats](#repeated-movement) the number of RELAY packets the server received i32, optional [chat flags](#text-chat-and-player-cards) byte. Sent right after the `HELLO` answer |
| 7 | `RELAY` | client → server | target id int (0 every other member), opaque bytes to the end of the frame |
| | | server → client | sender id int, opaque bytes |
| 8 | `REGIONS` | client → hub | the game family string |
| | | hub → client | count byte, then per game server: region code string, host string (empty: the address the client reached the hub on), port int, players int; then, appended, each server's name string in the same order (empty: none). An older hub stops after the list |
| 9 | `REGISTER` | game server → hub | key string, region code string ([configuration.md](configuration.md#region-codes)), host string (empty: see [hub.md](hub.md#addresses)), port int, players int, server name string (0 to 32 printable ASCII characters, empty: none); the first packet on the link, instead of `HELLO` |
| 10 | `UI` | both | opcode byte, then as [below](#ui-opcodes) |
| 11 | `HUB` | both | opcode byte, then as [below](#hub-opcodes): a game server's link to the hub |
| 12 | `SERVERS` | both | opcode byte, then as [below](#servers-opcodes): the live game server list |
| 13 | `ACCOUNT` | both | opcode byte, then as [below](#account-opcodes): logins at the hub, and proving them to a game server |
| 14 | `STATS` | both | opcode byte, then as [below](#stats-opcodes): totals and the game's own ladders, at the hub |
| 15 | `INTEGRITY` | game client and server | opcode byte and [game data check](#game-data-check) |
| 16 | `STATUS` | launcher and game server | [TLS discovery](#launcher-discovery-version-1) |
| 17 | `CHAT2` | both | [lobby, party and team messages](#text-chat-and-player-cards) |
| 18 | `CARD` | both | [player card and visibility](#text-chat-and-player-cards) |
| 19 | `ROSTER` | game server → client | [audience and validated seats](#text-chat-and-player-cards) |
| 20 | `SECURE_UDP` | game server → client | [secure datagram offer](#secure-udp-and-party-voice) |
| 21 | `VOICE_ROSTER` | game server → client | [party voice audience](#secure-udp-and-party-voice) |
| 22 | `RELAY_STATE` | both | [RAC3 movement over TCP](#rac3-movement-over-secure-udp) |
| 23 | `STATE_GENERATION` | server → client | [RAC3 party generation](#rac3-movement-over-secure-udp) |
| 24 | `PING` | both | [team markers](#rac3-team-pings) |
| 25 | `RESULTS` | both | [signed results and verified index](#signed-rac3-results) |
| 26 | `ADMIN` | service links only | [operator link and telemetry](#operator-link-and-telemetry) |
| 26 | `ROOMS` | game links only | [Room list, switches, blocks and host probes](lobby.md) |
| 27 | `WHISPER` | game links only | [Private text](lobby.md) |
| 28 | `GAME_ADMIN` | game links only | [Commands, receipts, pages and team assignment](#game-administration) |
| 29 | `SANCTION` | server → client | [Decision and appeal information](#game-administration) |
| 30 | `INVITE` | game links only | [Game invitations and directory](lobby.md) |
| 31 | `REPORT` | client → server | [Case, sample or relay complaint](#game-administration) |
| 32 | `MAPS` | both | [Custom maps](#custom-maps) |

`DATA`, `RELAY`, `TIME` and `CHAT` routing is in [game-server.md](game-server.md#routing).

## Launcher discovery (version 1)

STATUS is packet 16 on a fresh game connection after TLS 1.3 authentication. The launcher sends
a normal big-endian frame with body `10 01` (hex, id and version) instead of HELLO. The server
answers once and closes. No session, player identity, login proof or UDP datagram is involved.
Plaintext, other versions, extra bytes and requests after HELLO are refused. Older servers may
close on this separate connection. Their existing login and city-list packets stay usable.

The reply body is `u8 16, u8 1, u8 flags, i32 players, string name, string region, string rules,
string privacy, u8 count, string[count] recommendations`. Integers are big-endian, strings have
signed 16-bit UTF-8 byte lengths (-1 for empty). Bit 0 hides a server except by typed address.
Bit 1 locks admission. Other bits are reserved. The name is printable ASCII up to 32 bytes, the
region an existing region code. Both policy fields are required, up to 1024 bytes each. At most
eight endpoints use host:port or [IPv6]:port. Recommendations stop at one hop. Hidden servers
provide none. A status frame is bounded to 8192 bytes by the browser.

Discovery identifies the peer by lowercase SHA-256 of the leaf TLS SubjectPublicKeyInfo DER
obtained from the handshake. The separate Ed25519 player-login key and the certificate file
hash used for private endpoint pins retain their existing purposes. For clients advertising
HELLO bit 5 (`CLIENT_POLICY = 32`), the game service appends one string to the TCP-carried UDP
offer after the 8-byte resume token. It contains lowercase hex SHA-256 of UTF-8 rules, a zero
byte, then UTF-8 privacy. This lets the client reject a policy change before sending ACCOUNT.
The hub offer is unchanged. Old clients receive the old offer.

## PARTY opcodes

Behaviour: [game-server.md](game-server.md#parties).

| Opcode | Name | Direction | Payload |
|---|---|---|---|
| 0 | `CREATE` | client → server | description string, optional (an empty body means none), then the game family string, optional, then the players byte (game slots the console fills, 1 to 4, default 1), optional, then the size byte (game slots the room holds, 0 or absent: the family's), optional; answered with `INFO` |
| 1 | `JOIN` | client → server | join code string (6 characters, any case), then the game family string, optional, then the players byte, optional |
| 2 | `LEAVE` | client → server | none |
| 3 | `INFO` | server → client | code string, host id int, member count byte, then id int + name string per member, then description string; once either means something, the host's epoch int, then the count byte and ids int of the members away |
| 4 | `JOINED` | server → members | id int, name string, then, to clients that read `SLOTS`, the newcomer's slot byte |
| 5 | `LEFT` | server → members | id int |
| 6 | `END` | server → members | none; the host left, so the party is gone |
| 7 | `FIND` | client → server | the game family string, optional, then the players byte, optional; answered with `INFO` |
| 8 | `LIST` | client → server | the game family string, optional, then a flags byte, optional (bit 0: with adverts); allowed in or out of a party |
| | | server → client | count byte (at most `MAX_LISTED_PARTIES`, 32), then per party: code string, host name string, players byte (game slots filled: the member count for clients that never say), size byte (game slots), description string; with adverts, the advert's length short and its bytes |
| 9 | `HOST_CHANGED` | client → server | decline byte, count byte, then id int per member; from the host only (else `NOT_HOST`) |
| | | server → members | new host id int, epoch int (one more at each change) |
| 10 | `RESUME` | client → server | party code string (empty for a [lobby return](lobby.md)), session id i32, resume token i64 after the new HELLO, then with [repeats](#repeated-movement) the number of RELAY packets it received, i32 |
| | | server → members | id int, byte: 0 its connection dropped and its slot waits, 1 it came back |
| 11 | `KICK` | client → server | member id int; from the host only (else `NOT_HOST`) |
| 12 | `KICKED` | server → member | none; the host removed it from the party |
| 13 | `ADVERT` | client → server | opaque bytes to the end of the frame, at most `MAX_ADVERT_LENGTH` (512); from the host only (else `NOT_HOST`, or `NOT_IN_PARTY` outside a party) |
| 14 | `SLOTS` | server → members that read it | count byte, then id int + slot byte per member, then the party's size byte, then, to clients that ask for EXT_CAMPAIGN, the kind of room: 0 a match, 1 a [campaign](deadlocked.md#campaign-together); only to clients that set [client bit](#hello-client-bits) 1 (2) |
| 15 | `STATE` | client → server | state byte (0 `STAGING`, 1 `STARTED`), then a flags byte, optional (bit 0, `STATE_ADMITS_JOINS`: a started match still takes newcomers); from the host only (else `NOT_HOST`); no answer. An unknown state closes the connection |
| 16 | `LOADING` | client → server | seconds short: the client may be silent that long (at most `LOAD_IDLE_SECONDS`, 120), as while it loads a map; 0 ends it; no answer |

## UI opcodes

Behaviour: [lobby-screens.md](lobby-screens.md).

| Opcode | Name | Direction | Payload |
|---|---|---|---|
| 0 | `GET` | client → server | the game family string, then optionally u8: the newest description schema the client reads (2 when it stops at the family) |
| 1 | `DESCRIPTION` | server → client | revision int, then the JSON's UTF-8 bytes to the end of the frame; none (empty) keeps the game's own screens |
| 2 | `ACTION` | client → server | action key string (32 characters at most), value int, then optionally the text the player typed (200 characters at most, no control characters): a `server:<key>` action the player chose |
| 3 | `NOTICE` | server → client | Display text string. A structured operator broadcast adds kind u8 and action string only with EXT_NOTICES and OFFER_NOTICES. |

The optional game extension `EXT_NOTICES` (64) requires CLIENT_CHAT. Its
acknowledgement is `OFFER_NOTICES` (8) in the final game offer byte. The
client reads the trailer when present after text. Kinds are INFO (0),
WARNING (1) and MAINTENANCE (2). An empty action means dismiss only.
A nonempty action is `server:` and a key of 1 to 24 lowercase letters,
digits or underscores. Only deliberate selection sends UI ACTION with
the key alone and value zero. A notice never invokes an action on arrival.
Text is at most 256 Unicode scalars. A legacy broadcast splits on UTF-8
boundaries at 256 bytes per NOTICE. Existing menu responses stay text-only.

## HUB opcodes

Between a game server and the hub. Behaviour: [hub.md](hub.md).

| Opcode | Name | Direction | Payload |
|---|---|---|---|
| 0 | `REGISTERED` | hub → game server | listing id int, negotiated admin mask u32 if requested, optional [result schema u8](#signed-rac3-results) |
| 1 | `STATUS` | game server → hub | players i32, parties i32, then [server details](lobby.md#server-browser) when registration bit 4096 is acknowledged |
| 2 | `CLOSING` | game server → hub | none; the server is shutting down and leaves the list at once |
| 3 | `VERIFY` | game server → hub | request int, session token string; whose login a player's token is |
| 4 | `VERIFIED` | hub → game server | request int, account id long (0: no such session), account name string |
| 5 | `RESULT` | game server → hub | a finished game: family string, game name string, mode int, map int, duration int (seconds), winning team int (-1 none), count byte (at most 32), then per player: account id long (0 a guest), name string, team int (-1 none), kills int, deaths int, score int, won byte; no answer |
| 6 | `NAMES` | game server → hub | last verified sequence long |
| | | hub → game server | last available sequence long followed by up to 30 signed log strings |
| 7 | `NAMES_CHANGED` | hub → game server | no payload, request new entries |
| 8 | `NAME_SNAPSHOT` | both | empty request, then [signed snapshot fragments](#name-snapshot-transfer) when negotiated |

## SERVERS opcodes

Between a client and the hub. Behaviour: [hub.md](hub.md#the-server-list).

| Opcode | Name | Direction | Payload |
|---|---|---|---|
| 0 | `WATCH` | client → hub | game family string, optional u8 2 for [extended details](lobby.md#server-browser). Returns current listings then changes |
| 1 | `ADDED` | hub → client | id int, region code string, server name string (empty: none), host string (empty: the hub's address), port int, players int, parties int and negotiated details |
| 2 | `CHANGED` | hub → client | id int, players int, parties int and negotiated details. Includes metadata changes for extended watchers |
| 3 | `REMOVED` | hub → client | id int; the server closed, said `CLOSING` or went quiet |

## ACCOUNT opcodes

See [player keys](player-keys.md) for the exact signed strings and [accounts](accounts.md) for legacy tokens.
The game sends [HELLO flags 254 for discovery and 255 for a game](#rac3-packet-and-capability-table), relay protocol, build,
disc, width and mod state on both links. The launcher's hub login sends flag 8 and a full
trailer with mod state `none`. Older clients can omit the flags and trailer. After the offer, each authenticated service runs its own BEGIN and CHALLENGE.
Both PROOF and GUEST receive LOGGED_IN with an empty token and created byte 0. The game waits
for admission before sending party requests. A guest has account id 0 and no stats grant.

| Opcode | Name | Direction | Payload |
|---|---|---|---|
| 0 | `LOGIN` | client → hub | name string, password string. Only legacy hubs register new names by password. |
| 1 | `LOGGED_IN` | hub → client | account id long, name string (as registered), session token string, created byte (1: this login registered it) |
| | | game server → client | account id long, name string, empty token, 0; the answer to `TOKEN` |
| 2 | `TOKEN` | client → game server | the session token from the hub's `LOGGED_IN` |
| 3 | `LOGOUT` | client → hub | the session token; it stops working |
| 4 | `BEGIN` | client → service | request one challenge |
| 5 | `CHALLENGE` | service → client | signed challenge string |
| 6 | `PROOF` | client → service | signed proof string, answered with `LOGGED_IN` and an empty token |
| 7 | `GUEST` | client → service | guest name string, scoped install id string |
| 8 | `IDENTITY` | launcher → hub | [launcher request](player-keys.md#launcher-requests) string, password string (empty except during legacy or website migration) |
| 9 | `REPLY` | hub → launcher | public response string |
| 10 | `BOT` | client → game server | a [bot's](#bots) ticket string |

## STATS opcodes

Between a client and the hub. Every request carries the game family string right after the opcode,
then the fields below. Answers carry only the fields below, with no family ahead of them. Each
`LADDER` and `CAREER` opcode answers one of the game's own Medius requests, so a lobby can map them
one to one. Behaviour: [stats.md](stats.md).

| Opcode | Name | Medius request | Direction | Payload |
|---|---|---|---|---|
| 0 | `TOTALS` | | client → hub | account id long |
| | | | hub → client | account id long, family string, games int, wins int, kills int, deaths int, score long (all 0 before a game) |
| 1 | `LADDER_WRITE` | `LADDER_STATS_WRITE` 4/0x0B | client → hub | ladder type int, count byte (at most 100), then the values int; the logged-in account's own row, replaced |
| | | | hub → client | none (else `NOT_LOGGED_IN` or `TRY_LATER`) |
| 2 | `LADDER_READ` | `LADDER_STATS_READ` 4/0x0D | client → hub | account id long, ladder type int |
| | | | hub → client | account id long, ladder type int, count byte, then the values int (count 0: none written) |
| 3 | `LADDER_PAGE` | `LADDER_PAGE` 4/0x0F | client → hub | ladder type int, sort index byte (0-99), descending byte, start position int (from 1), count byte (at most 32) |
| | | | hub → client | total int (accounts on the ladder), count byte, then per row: position int, account id long, name string, count byte and the values int |
| 4 | `LADDER_POSITION` | `LADDER_POSITION` 1/0xF1 | client → hub | account id long, ladder type int, sort index byte, descending byte |
| | | | hub → client | account id long, position int (0: not on the ladder), total int |
| 5 | `CAREER_WRITE` | `CAREER_STATS_UPLOAD` 1/0x11 | client → hub | bytes to the end of the frame (at most 256); the logged-in account's own, replaced |
| | | | hub → client | none (else `NOT_LOGGED_IN` or `TRY_LATER`) |
| 6 | `CAREER_READ` | the Stats of account info and player lists | client → hub | account id long |
| | | | hub → client | account id long, the bytes to the end of the frame (none: never written) |

A `LADDER_WRITE` over 100 values, a `CAREER_WRITE` over 256 bytes or a sort index of 100 or more
closes the connection.

## ERROR reasons

| Reason | Name | Meaning |
|---|---|---|
| 0 | `PARTY_NOT_FOUND` | no party has that code, or it belongs to another family and the client named none |
| 1 | `PARTY_FULL` | the party has no room |
| 2 | `ALREADY_IN_PARTY` | a session belongs to one party at a time |
| 3 | `NOT_IN_PARTY` | the request needs a party |
| 4 | `NOT_HOST` | only the host may send it |
| 5 | `RESUME_REFUSED` | its slot is gone, or the token is wrong |
| 6 | `OTHER_GAME` | the party plays another game family; the party's family string follows |
| 7 | `REGION_KEY` | the hub asks for another key; the server stops trying |
| 8 | `HUB_FULL` | the hub lists 32 servers; the server tries again |
| 9 | `WRONG_PASSWORD` | the account exists and the password is not its own |
| 10 | `INVALID_ACCOUNT` | a name or password the hub does not take |
| 11 | `SESSION_INVALID` | an invalid proof or an unknown, expired or ended token |
| 12 | `TRY_LATER` | too many wrong passwords from the address, the hub unreachable, its database down, or a request over the hub's rate |
| 13 | `NOT_LOGGED_IN` | a stats write on a hub connection with no account login |
| 14 | `MATCH_STARTED` | the party's match is running and its host takes no newcomers |
| 15 | `INCOMPATIBLE` | the client cannot play in that party; a string follows: `protocol N` (the party plays relay protocol N), `width N` (the room has N slots, more than the client's game shows), `custom maps` (the room plays a [custom map](#custom-maps)), `disc`, `build` or `protocol` (a [campaign's room](deadlocked.md#campaign-together) on another disc or build, or a game that cannot play it), or, answering `HELLO`, `update N` (the server takes relay protocol N or later; the connection closes) |
| 16 | `ALREADY_PLAYING` | another game on this server needs consent to close. Retry with a fresh challenge and signed replacement consent |
| 17 | `MODS` | Turn off mods to play online. The message string follows, then the connection closes |
| 18 | `GAME_DATA` | Data mismatch or required check, followed by a message string |
| 19 | `ROOM_PASSWORD` | Wrong server or room password |
| 20 | `POLICY_CHANGED` | Refresh the listing before retrying |
| 21 | `FILTERED` | Room policy refused admission |
| 22 | `SECURE_ONLY` | The request requires TLS |
| 23 | `RESERVATION_EXPIRED` | The seat reservation is no longer valid |
| 24 | `ADDRESS_LIMIT` | Too many connections from this address. No payload. The connection closes after the [refusal](limits.md#tcp-admission) |

## Feature bits

`UDP`'s feature bits say which requests this server takes, since an unknown one closes the
connection. A client from before them stops reading at the port.

| Bit | Value | Constant | The sender takes |
|---|---|---|---|
| 0 | 1 | `FEATURE_KICK` | `PARTY KICK` |
| 1 | 2 | `FEATURE_RESUME` | `PARTY RESUME` |
| 2 | 4 | `FEATURE_ADVERT` | `PARTY ADVERT` |
| 3 | 8 | `FEATURE_RELAY` | `RELAY` |
| 4 | 16 | `FEATURE_REGIONS` | `REGIONS` |
| 5 | 32 | `FEATURE_UI` | `UI` |
| 6 | 64 | `FEATURE_SERVERS` | `SERVERS` |
| 7 | 128 | `FEATURE_KEYS` | signed logins over TLS for `CLIENT_KEYS` clients |

A game server offers bits 0 to 3 and 5 (47). The hub sends a `UDP` offer too, with token and port
0 (it takes no datagrams) and bits 4 and 6 (80); a game server sends neither, since the list is the
hub's. For clients offering `CLIENT_KEYS` over TLS, add `FEATURE_KEYS` (128) to each offer.
That gives 175 for the game and 208 for the hub. Plain connections keep the old feature byte.

## HELLO client bits

The optional byte after the name in `HELLO`. What each promise changes is in
[game-server.md](game-server.md#resuming).

| Bit | Value | Constant | The client |
|---|---|---|---|
| 0 | 1 | `CLIENT_RESUMES` | comes back with `RESUME` after a drop |
| 1 | 2 | `CLIENT_SLOTS` | reads `SLOTS` |
| 2 | 4 | `CLIENT_KEEPS_ALIVE` | sends `TIME` every few seconds |
| 3 | 8 | `CLIENT_KEYS` | understands signed challenge and guest logins |
| 4 | 16 | `CLIENT_INTEGRITY` | accepts game data challenges |
| 5 | 32 | `CLIENT_POLICY` | requests the policy hash in the game offer |
| 6 | 64 | `CLIENT_CHAT` | accepts chat, cards and roster snapshots |
| 7 | 128 | `CLIENT_EXTENDED` | appends a u32 after the mod state |

<a id="discovery-and-chat-negotiation"></a>
### RAC3 packet and capability table

Both discs send HELLO **254** for discovery and **255** on the game link. The big-endian u32 after the mod
string `none` is **48** on the first connection because the configured address
may be a locked standalone game server. A hub reads only EXT_RESULTS. The game link
requests **32767** (`00 00 7f ff`) with moderator badges, voice mute updates
and personalized Quick Match. TCP 20 still grants up to **7**.
The normal unlocked game offer ends in **251** (chat, filters, notices, rooms,
invitations, TLS reconnect and Quick Match), or **123** without Quick Match.
Channel authentication adds 4. The hub does
not append this byte. It may announce the results index immediately after the offer.
Older clients may omit the word or request only a subset.
TCP 24 announces pings independently, even when UDP is unavailable.

Read numbers within their own field. Flag values are masks in decimal unless marked
hexadecimal. Packet IDs, relay kinds and datagram kinds are ordinal values.

This is the one list of the HELLO bits, for the server and for every game. A new bit gets its row
here first, also when only one game uses it.

| Field | Value | Name | Purpose or requirement |
|---|---:|---|---|
| TCP | 0 | HELLO | Version and name, optional client flags and trailer. Reply assigns a session. |
| TCP | 1 | PARTY | Room operations, including SLOTS opcode 14 with a final capacity byte on current servers |
| TCP | 2 | CHAT | Legacy party text |
| TCP | 3 | DATA | Legacy host routing |
| TCP | 4 | ERROR | Refused request |
| TCP | 5 | TIME | Clock and keep-alive |
| TCP | 6 | UDP | Offer on TCP, including server features and resume token |
| TCP | 7 | RELAY | Directed or broadcast game frame |
| TCP | 8 | REGIONS | Hub region list |
| TCP | 9 | REGISTER | Game server registration at the hub |
| TCP | 10 | UI | Screen description, actions and notices |
| TCP | 11 | HUB | Game server and hub commands |
| TCP | 12 | SERVERS | Live city list |
| TCP | 13 | ACCOUNT | Hub and game login |
| TCP | 14 | STATS | Hub statistics and verified ladders |
| TCP | 15 | INTEGRITY | Map data checks and optional fair play observations |
| TCP | 16 | STATUS | Separate launcher TLS query before login |
| TCP | 17 | CHAT2 | City, party or team chat |
| TCP | 18 | CARD | Player details and privacy. First submission subscribes to chat. |
| TCP | 19 | ROSTER | Chat audience and validated seats |
| TCP | 20 | SECURE_UDP | Authenticated datagram grant and directional keys after LOGGED_IN |
| TCP | 21 | VOICE_ROSTER | Party voice revision, mode and eligibility |
| TCP | 22 | RELAY_STATE | Sequenced movement fallback, same body as secure kind 2 |
| TCP | 23 | STATE_GENERATION | Movement generation, zero when inactive |
| TCP | 24 | PING | Team marker generation, add or cancel |
| TCP | 25 | RESULTS | Signed results and verified index |
| TCP | 26 | ADMIN | Authenticated service links only |
| TCP | 26 | ROOMS | Game links only, separate from ADMIN |
| TCP | 27 | WHISPER | Private text and delivery result |
| TCP | 28 | GAME_ADMIN | TLS commands and results, called PACKET_ADMIN in the game |
| TCP | 29 | SANCTION | Decision, duration, author, reason and appeal |
| TCP | 30 | INVITE | Game invitations and directory |
| TCP | 31 | REPORT | Manual case and supporting observations |
| TCP | 32 | MAPS | [Custom maps](#custom-maps), offers, room maps and downloads |
| HELLO u8 | 1 | CLIENT_RESUMES | Request session retention on a game link |
| HELLO u8 | 2 | CLIENT_SLOTS | Stable client indices |
| HELLO u8 | 4 | CLIENT_KEEPS_ALIVE | Periodic TIME |
| HELLO u8 | 8 | CLIENT_KEYS | Signed login or verified guest |
| HELLO u8 | 16 | CLIENT_INTEGRITY | Game data challenges |
| HELLO u8 | 32 | CLIENT_POLICY | Append the policy string to the game offer |
| HELLO u8 | 64 | CLIENT_CHAT | Append the chat byte to the game offer |
| HELLO u8 | 128 | CLIENT_EXTENDED | Read one u32 after the mod declaration |
| HELLO u32 | 1 | EXT_SECURE_UDP | Request TCP 20 over authenticated TLS |
| HELLO u32 | 2 | EXT_VOICE | Requires secure UDP and chat. Party audio also requires a card. |
| HELLO u32 | 4 | EXT_RELAY_STATE | Requires secure UDP. Works without chat or voice. |
| HELLO u32 | 8 | EXT_PING | Requires chat and a card. Uses TCP only. |
| HELLO u32 | 16 | EXT_RESULTS | [Signed results and verified index](#signed-rac3-results) |
| HELLO u32 | 32 | EXT_FILTERS | Requires chat. Negotiates [room policy and moderation](#room-policy-and-moderation). |
| HELLO u32 | 64 | EXT_NOTICES | Structured operator notices with CLIENT_CHAT |
| HELLO u32 | 128 | EXT_ROOMS | Named lobby, private text, host probes and TLS resume |
| HELLO u32 | 256 | EXT_ADMIN | TLS game link with EXT_FILTERS, negotiated in HELLO |
| HELLO u32 | 512 | EXT_INVITES | Requires EXT_ROOMS |
| HELLO u32 | 1024 | EXT_FAIRPLAY | [Optional observations](#fair-play-observations) on TCP 15 |
| HELLO u32 | 2048 | EXT_SCORE_PING | Party round trips on TIME replies with EXT_FILTERS |
| HELLO u32 | 4096 | EXT_MODERATOR | Accept role byte 5 in TLS EXT_ADMIN rosters |
| HELLO u32 | 8192 | EXT_VOICE_MUTE | Receive voice mute updates on GAME_ADMIN 11 with EXT_ADMIN |
| HELLO u32 | 16384 | EXT_QUICK_MATCH | Request a [Quick Match preference](#quick-match-preference) with EXT_FILTERS |
| HELLO u32 | 32768 | EXT_STATE_REPEAT | [Repeated movement](#repeated-movement). Requires EXT_RELAY_STATE. Packet 20 grants it. |
| HELLO u32 | 65536 | EXT_MAPS | Ask for [custom maps](#custom-maps) |
| HELLO u32 | 131072 | EXT_LATE_JOIN | [Join running matches](#late-joins) and take players who do |
| HELLO u32 | 262144 | EXT_BOTS | Run [bots](#bots) for its own game |
| HELLO u32 | 524288 | EXT_STATE_COMPACT | [Short movement](#short-movement). Requires EXT_STATE_REPEAT. Packet 20 grants it. |
| HELLO u32 | 1048576 | EXT_CAMPAIGN | [Deadlocked's campaign together](deadlocked.md#campaign-together). Requires EXT_RELAY_STATE. Packet 20 grants it to Deadlocked's games. |
| TCP 6 features u8 | 1 | FEATURE_KICK | Host kick |
| TCP 6 features u8 | 2 | FEATURE_RESUME | Server supports session return |
| TCP 6 features u8 | 4 | FEATURE_ADVERT | Party adverts |
| TCP 6 features u8 | 8 | FEATURE_RELAY | Peer relay |
| TCP 6 features u8 | 16 | FEATURE_REGIONS | Region query |
| TCP 6 features u8 | 32 | FEATURE_UI | Server screens |
| TCP 6 features u8 | 64 | FEATURE_SERVERS | Live server list |
| TCP 6 features u8 | 128 | FEATURE_KEYS | Login challenge |
| TCP 6 final u8 | 1 | OFFER_CHAT | Enables TCP 17 to 19 |
| TCP 6 final u8 | 2 | OFFER_FILTERS | Enables room policy and moderation |
| TCP 6 final u8 | 4 | OFFER_LOCKED | Channel password required |
| TCP 6 final u8 | 8 | OFFER_NOTICES | Optional structured notice trailers |
| TCP 6 final u8 | 16 | OFFER_ROOMS | [Lobby rooms and whispers](lobby.md) |
| TCP 6 final u8 | 32 | OFFER_INVITES | [In-game invitations](lobby.md) |
| TCP 6 final u8 | 64 | OFFER_RECONNECT | [Token-only TLS resume](lobby.md) |
| TCP 6 final u8 | 128 | OFFER_QUICK_MATCH | LIST2 flag 32 marks a suitable host |
| TCP 16 flags | 1, 2 | Hidden, locked | Suppress recommendations, require CHANNEL2 or refuse admission when closed |
| PARTY LIST flags | 1 | LIST_ADVERTS | Include advert bytes |
| PARTY STATE flags | 1 | STATE_ADMITS_JOINS | Allow [late joins](#late-joins) |
| RELAY kind | 1, 2, 3 | ROOM_PACKET, OBJECT, OBJECT_RELEASE | Untyped message and object lifetime |
| RELAY kind | 4, 5 | OBJECT_WIDE, MATCH_END_WIDE | Reliable companions for slots above eight |
| RELAY kind | 6, 7 | ROOM_STATE, ROOM_REQUEST | Host snapshot and player request |
| RELAY kind | 8, 9, 10 | REPLAY, KINDS, TYPED | Directed replay, capability announcement and flagged game message |
| RELAY kind | 11, 12 | WORLD_REQUEST, WORLD | The running match for a [late player](#late-joins) |
| TYPED flags | 0x10, 0x40, 0x80 | Send flags | Either of the first two requires TCP. Only flags 0 or 0x80 on validated class 2 channel 9 can use secure movement. |
| Legacy UDP kind | 0, 1 | BIND, STATE | Token and host routing |
| Secure UDP kind | 0 | BIND | Endpoint, listening flag and acknowledgement |
| Secure UDP kind | 1 | VOICE | Opus audio |
| Secure UDP kind | 2 | RELAY_STATE | Movement or eight-byte path probe |
| Secure UDP kind | 3 | STATUS | Speaker waiting or muted |
| PING flags | 0x03, 0x04, 0xf8 | Kind, cancel, local ordinal | Low two bits select the icon, bit 2 cancels, upper five bits select the local player |

The hub offer ends at the resume token. On a game link start with flags 30 for slots,
keep-alive, keys and integrity. Discovery alone (62) adds a 66-byte policy string,
chat alone (94) adds one byte, and both (126) add 67 bytes in that order.
An extended client adds 128 to its flags. For example, 222 with mask 3 requests
voice and chat without discovery, and 190 with mask 5 requests discovery and
movement without chat. Legacy clients may stop after the name. Their offers have
neither suffix. See [lobby extensions](lobby.md) for packets 26, 27 and 30.

[STATUS](#launcher-discovery-version-1) runs on a separate TLS connection without HELLO.
Bit 32 requests the commitment to that policy during game login. The string contains
`00 40` followed by 64 lowercase hex digits. The client consumes the optional final
chat byte **before** validating the policy against the approved TLS key. A catalog
login requires a matching policy even when chat is available. A missing or changed
policy stops that login before ACCOUNT or CARD.

On legacy routes an older server may omit either extension. A missing chat byte or a
clear bit 0 selects party CHAT only. With bit 0 set (`OFFER_CHAT = 1`), the first
[CARD](#text-chat-and-player-cards) after login subscribes the session to chat and rosters.

## HELLO client details

Newer clients end `HELLO`, after the client bits, with what they play. Each field is optional, in
this order, and a client that stops before one gets the default.

| Field | Default | Meaning |
|---|---|---|
| relay protocol, unsigned short | 0 | The `RELAY` payloads the client speaks. Every member of a party speaks the host's: a different one is refused with `INCOMPATIBLE`. Below `MIN_CLIENT_PROTOCOL` the hello is refused |
| build string | empty | Up to 32 characters, logged only |
| disc region byte | 0 | `DiscRegion`: 0 unknown, 1 PAL, 2 NTSC-U, 3 NTSC-J; logged |
| width byte | 0 | The most players a room of the client's game shows; a room with more slots refuses it with `INCOMPATIBLE`, and its own room is no wider. 0: not said, which counts as the disc's rooms in the online games' families, 8 or 10 |
| mod state string | absent | `none` or comma-separated mod IDs |
| extensions u32 | 0 | Only with CLIENT_EXTENDED, see [secure UDP](#secure-udp-and-party-voice) |

The optional HELLO mod state follows width as a UTF-8 string (up to 512 bytes).
Only the four bytes `none` pass. A list of mod IDs, an empty string or a partial
field fails before login on both links. An extended HELLO must include the
declaration. Older clients can omit the field when `ALLOW_MISSING_MOD_STATE`
is true, the default. Both services log missing fields.
The game checks its loaded modules and mounts before connecting, so a modded
launch shows their names locally and sends no HELLO.

### Game data check

Only members advertising client bit 4 (16) in family `rac3-60-1` or `rac4-60-1` receive packet 15 challenges.
The server starts a match generation on the transition to STARTED, clears it on
STAGING and sends an initial challenge while the map loads. The game replies on
the game link when the map and heroes are ready. The first check holds the map
release. Subsequent checks run every 30 seconds without pausing play.

| Opcode | Direction | Payload after opcode (big endian) |
|---|---|---|
| 0 initial, 1 periodic | server to game | manifest u8 (1), sample u8 (0 through 4), match u32, round u32, random nonce (32 bytes) |
| 2 answer | game to server | match u32, round u32, shared digest (16 bytes), disc digest (16 bytes) |
| 3 release | server to game | match u32, round u32, after successful initial comparison |

Each digest uses keyed BLAKE2b with output size 16, keyed with the nonce.
The first ten challenge bytes after the opcode prefix both messages, then
the loaded map byte. Game fields retain their little-endian representation.

* Shared digest appends the fix byte (bit 0 enables simulation fixes, bit 1
  enables the input delay fix), settings bytes 17C..17D, 180..19D and 19F
  (hex), then fields 04..08, 0B, 1E..1F, 21, 24..2B and 30..37 of each
  of 25 gadget and weapon records in order. Finish with class IDs (four
  bytes each) starting at the sample index and stepping by five entries.
* Disc digest appends the region byte (1 PAL, 2 NTSC-U) and the corresponding
  four-byte weapon damage constant for that sample. A random starting sample
  rotates through all five groups. Each round has a new nonce.

One vote per participating session, regardless of controllers. Count the first
complete reply for the pending match and round. A late join triggers a fresh
initial check after the current vote. Departures discard that member's vote.
Allow the configured load window plus 10 seconds initially, shortened to 10
seconds when all participants have answered or finished loading. Periodic
checks allow 10 seconds. A missing answer counts as neither a vote nor
a mismatch. With REQUIRE_INTEGRITY, protocol 1 without HELLO bit 16
and three consecutive unanswered rounds with other traffic both get
ERROR 18 with "This server needs the game data check." Loading, silence,
a valid reply or a reconnect clears the count. Voting stops
immediately on the host's reliable channel 5 end broadcast (command 0x82),
accepted RESULTS FINAL, STAGING on map unload or room closure. LOADING 0
also occurs on hero attachment and only shortens the load deadline.
Require strictly more than half the replies to agree, first across
discs, then within each surviving disc group. A singleton has no comparison.
A tie or an outvoted host ends the match without succession. Everyone gets
error 18 before END. Only an outvoted host triggers a [host review](game-server.md#game-data-disagreement).
Other outliers get an individual error before KICKED. A host who misses
three required checks also ends the match. The host receives the required
check message and other members receive END. Legacy members have no vote.
The checks compare client reports. They cannot establish that a client ran
unmodified code.

### Fair play observations

Game HELLO extension bit 10 (1024, `EXT_FAIRPLAY`) requests observations over the
game TCP connection. It requires no UDP keys, chat or voice. A supporting server
sends packet 15 opcode 4 only to members requesting it. Until that arrives with
a nonzero generation the client sends no observations. Old servers ignore the
bit, old clients receive no new opcodes and both sides keep the original challenge
format. The challenges and their outcomes are independent of the new reports.

| Packet 15 opcode | Direction | Body after opcode, big endian |
|---|---|---|
| 4 OBSERVE | server to game | party movement generation u32, zero in staging, optional request for activity summaries u8 (1) |
| 5 CLAIM | game to server | generation u32, subject session u32, settings slot u8, overlay u8, mode u8, checks u8, row count u8, rows |
| 6 ACTIVITY | game to server | generation u32, own settings slot u8, any activity u8 (0 or 1) |

An absent or zero activity request disables opcode 6. Only a server with
`FAIRPLAY_AFK=true` requests activity for a started match. Each new generation
replaces the previous request.

A claim contains 1 to 61 rows of 20 bytes each. Ages strictly decrease from at
most 60000 ms to 0. The final row is the trigger and its checks must equal
the nonzero header mask. The largest claim after the packet id is 1234 bytes.

| Byte | Value |
|---|---|
| 0 | age before trigger u16 ms |
| 2, 4, 6 | X, Y, Z in world units multiplied by 64, rounded and saturated to u16 |
| 8 | health times 100 as i16, −32768 for nonfinite |
| 10, 11 | weapon id u8 (0 unknown), vehicle u8 (0 on foot, 1 to 3 game kind plus one, 255 unknown) |
| 12 | context u8, spawn 1, dead 2, reliable placement 4, knockback 8, delay 16, loss 32, riding 64, stale 128 |
| 13 | checks u8, speed 1, displacement 2, fire interval 4, ammo 8, health 16, damage 32 |
| 14, 16 | nonempty weapon mask u16, observed interval u16 ms (0 absent, saturated) |
| 18, 19 | damage u8 (saturated), credited weapon id u8 |

The server supplies the reporting identity and checks the admitted seats, map
(including its split-screen overlay), mode, generation and host relationship.
One endpoint must be the host. Claims against the same subject session within
a minute count once across masks, seats and reporters. A generation change
retires old measurements. The minute limit survives a membership change in
the same match. Neither the server nor the game applies a penalty for a flag.

## Relay payloads

This is Up Your Arsenal's side (`rac3-60-1`, `rac3-pal-1` and `rac3-ntsc-1`). Deadlocked's messages
are in [deadlocked.md](deadlocked.md#relay-payloads). The server checks the whole message against its
party before forwarding. Older envelopes remain valid. Other families
keep their own opaque bodies. The first byte is the relay kind.

| Kind | Name | Delivery |
|---|---|---|
| 1 | `ROOM_PACKET` | class byte, channel byte, then the game's message. Class 2 channel 9 (four pad samples of one local player; bit 25 of the message's word at +0x14 names which) and channel 0 (a player's command; its first byte is the player's slot) are **replaceable**: the newest per sender, channel and player is enough. Every other room packet is reliable. At most 0x600 bytes after the kind, what the game's inbox takes |
| 2 | `OBJECT` | reliable |
| 3 | `OBJECT_RELEASE` | reliable |
| 4 | `OBJECT_WIDE` | reliable, host only |
| 5 | `MATCH_END_WIDE` | reliable, host only |
| 6 | `ROOM_STATE` | reliable, host only |
| 7 | `ROOM_REQUEST` | reliable |
| 8 | `REPLAY` | reliable: empty, asks the publisher for a directed copy of its objects |
| 9 | `KINDS` | reliable: empty or one byte, the sender takes typed room packets |
| 10 | `TYPED` | the game's send flags byte, then a `ROOM_PACKET`'s class, channel and message. Channels 9 and 0 are replaceable as for kind 1 unless a flag of 0x50 asks for reliable delivery; everything else is reliable. At most 0x600 bytes after the kind and flags |
| 11 | `WORLD_REQUEST` | reliable: a u32 request number, to the host only, while the match runs |
| 12 | `WORLD` | reliable, from the host to one member: the request's number u32, part u8, part count u8, then data the server does not read. At most 1024 bytes after the kind |
| other | | invalid for these families |

One item per send. Integers in the relay envelope are big endian. Console fields use little
endian. Only class 2 is relayed. Typed flags may use bits 0xD0. Lengths below exclude the
class, channel and optional send flags. Empty, truncated, trailing and unregistered
application messages are discarded. `INVALID` counts malformed and unauthorized sends
unless the generic check has already counted `AUTHORITY` for that frame. A send that
reaches nobody is accepted unchecked: a host still alone publishes its first settings
before the map is set, and a send can name a member who has just left.

| Channels | Bytes | Checks |
|---|---|---|
| 0, 10 | 28, 32 | Sender owns slot at byte 0, finite vectors |
| 1, 2, 3, 4 | 32, 3, 36, 12 | Damage vector, trigger command 1–4, vehicle UID type 3, killer in range, −1, or −10 to −7 for a unit class (func_L39_0066F558), and sender owns victim |
| 5 | 104 | Command at 12. Probes 128 and 129, host state 0–7, host scores 130 |
| 7 | 24–128 | Internal byte count, client, op, UID, time, argument, then class data |
| 9 | 32–59 | 24-byte header, eight input bytes, packed changes, optional 17-byte extension |
| 11 | 8 | Moby link on levels 41, 42, 45, 51, 52 or 55, index below 256 |
| 12 | 12 + encoded count | Six bits from word 0 at bit 4. Three sender bits from bit 10. Vehicle word, two-byte player events, script data or objective credits at eight slots or negotiated width |
| 14, 15 | 36, 16 | Gadget index below 25 and sender owns the slot in byte 2, impulse target low nibble at 13. See the fifth bit below |
| 16 | 88 | Local count 1 or 2 for one account, ratings, team and skin pairs, two 16-byte names, eight-byte clan |
| 17 | 32 | Local ordinal 0 or 1. Edit 0 or 6, leave 1, host releases 2–4, loaded 8. Only edits carry identity |
| 18, 19 | 4 | Host answer 0–5, talking flag 0 or 1 to host |

Channel 7 creates (op 0) have total lengths 52, 68, 32, 28, 40 and 28 for classes
0x109A, 0x109D, 0x109F, 0x19F6, 0x1A1B and 0x1A91 respectively. Updates (1) carry a
target in the header or a 4, 8, 12, 16 or 52 byte variant selected by the argument.
Destroy (2) repeats the UID, group (3) appends up to ten unit IDs, request and handoff
(4 and 5) add a word, claim (6) names the successor. Every op names the sender's own
client in its header, and a create or group also as the UID's creator. Groups are
for maps 41, 42, 44, 51, 52 and 54 only; class 0x109D spawns only there, and maps 46-49
spawn only 0x109F. Ownership is not checked: any console destroys a unit it sees die, a
Shock Droid's attack message hands it to its target's console without a handoff, and a
handoff or claim takes effect only when it falls due on each console. Channel 9 uses bit 25 of word +20 for the sender's
local ordinal. Its high nibble selects four changes of 5, 10, 15 or 19 bits each, packed
MSB first and rounded up once. Bit 24 adds the extension.

The game has four bits for a player's number in ids, shots and pushes. A room of more than 16 slots
adds the fifth. Smaller rooms read four and ignore the others, but for a shot with bit 4 or 5 set, which is
refused in them as it always was:

| Where | The creator or slot |
|---|---|
| An id (UID): player, unit, shot | Bits 28 to 31, and 16 more if bit 23 is set |
| Channel 14, byte 2 | The low five bits instead of four; bit 5 is clear |
| Channel 15 | Byte 13's low nibble as before, and the whole slot in byte 15. The two must agree |

Kind 2 starts with four 32-bit words for id, type, owner and creator. Type 0 carries 144
bytes of player data with slot at +84. Type 1 carries 420 bytes of host settings, optionally
followed by revision and then clock epoch (four bytes each). Released settings have owner
−1. Kind 3 destroys a known id. Kind 4 carries the id, 736 bytes of extra slots (744
in rooms over 16, the last eight holding the talking flags of clients 8 to 23) and optional
revision. Both halves must match target, publisher, id and revision within a party generation.
Kind 5 carries width then nine bytes per slot over eight, immediately before host scores.
Host change cancels partial pairs and permits the new host to publish shared settings.
Its first copy can still name the host that left; a departed client's slot counts as empty.

Kind 6 begins with version 1, width, count. Each 30-byte record holds client with sibling
in bit 7, ready byte, team and skin words (16-bit), eight-byte clan and 16-byte name.
The optional tail has session and sequence (two 32-bit words) per record. Kind 7 has
op 1, local ordinal, team, skin and state (16-bit). Its optional 29 bytes hold edit mask,
32-bit sequence, name and clan. Active names must terminate within 16 bytes and clan tags
within five. Kind 9's optional byte 1 is a host announcement.

What each delivery means for limits and slow receivers is in
[game-server.md](game-server.md#relay-delivery) and [limits.md](limits.md#the-game-server).

## Datagrams

UDP runs on the game server's TCP port. Datagrams have no length prefix and are at most 1,200 bytes.
Integers are big-endian. Behaviour: [game-server.md](game-server.md#udp).

| Direction | Layout |
|---|---|
| client → server | session id int, token long, kind byte, then the kind's payload |
| server → client | kind byte, then the kind's payload |

| Kind | Name | Payload |
|---|---|---|
| 0 | `BIND` | client → server: none |
| 1 | `STATE` | client → server: target id int, opaque bytes to the end; server → client: sender id int, opaque bytes |

## Text chat and player cards

HELLO client bit 64 requests this extension. A game server that accepts it appends one byte
at the end of the UDP offer, after the resume token and any requested discovery policy
string, with bit 0 set. A missing byte or clear bit means legacy
party CHAT only. The hub does not participate. The first CARD after login subscribes the
connection. A client without this extension never receives packets 17 through 19.

All integers below are big endian. A string has a two-byte byte count followed by strict UTF-8
(0xffff for empty). Every message and roster occupies one TCP frame.

| Id | Name | Direction | Body |
|---|---|---|---|
| 17 | CHAT2 | client to server | channel u8, format u8, message id u32, body to end |
| 17 | CHAT2 | server to client | sender session u32 followed by the same fields |
| 18 | CARD | client to server | fields below, then visibility u8 (0 hidden, 1 visible) |
| 18 | CARD | server to client | session u32, public card |
| 19 | ROSTER | server to client | host session u32 (0 lobby), member count u8, members, seat count u8, seats |

Channels are lobby 0, party 1 and team 2. Only non-party sessions share [lobby rooms](lobby.md).
A room holds up to 64 players across discs. Legacy clients see a window of up to 32. Party and team delivery includes the sender. Team delivery
requires all local players on a console to have the same validated team. Incomplete, mixed
or individual teams get no team messages. There is no fallback to a wider audience.

Format 0 is 1 to 128 UTF-8 bytes, without a length prefix, control codes or line breaks. Format 1
is one byte, localized by the recipient. IDs 0 to 7 mean Good game, Help, Attacking the base,
Defend the base, Thanks, Sorry, Follow me and On my way. Message ids are nonzero and scoped
to the sending session. Zero denotes a legacy CHAT translated to a party line. Party text
alone also translates back to packet 2 for older recipients. Both encodings share a bucket
of five sends and one refill per second. Lobby rooms keep at most twenty lines for two minutes in memory.
Operational logs exclude message bodies.

Card fields in order are platform u8 (Windows 0, Linux 1, macOS 2, Android 3, other 4),
other-platform string (1 to 16 printable ASCII bytes for other, empty otherwise), input u8
(Xbox 0, PlayStation 1, Switch 2, other pad 3, keyboard and mouse 4, touch 5), version
and build strings (1 to 32 printable ASCII bytes each), official u8 (0 or 1), mod-state
string (up to 512 UTF-8 bytes) and visibility u8 (0 or 1). The server accepts only
`none`. A different declaration gets ERROR 17 (MODS) before any card publication,
even if the card is hidden. These fields are self-reported. Send changes only,
at least two seconds apart. A public card is one byte (0 unavailable, 1 hidden, 2 visible)
followed by the card fields only for 2. The server retains the full declaration for policy.

Each member is session u32, roster name string, account u64 (0 guest), DME client u8
(255 lobby), public card. Each seat is session u32, local ordinal u8, game slot u8, team
u8 (255 unassigned or individual). The server derives seats from accepted host settings
including the paired wide extension, in ascending slot order within a console. A full
snapshot replaces the previous one on membership, host or seat changes. The receiver
derives system events from these changes. No player packet can supply a system line,
sender name or team assignment.

## Secure UDP and party voice

The game connection can set HELLO bit 7 (128) and append **one big-endian u32 after the
mod-state string**. Bit 0 requests secure datagrams, bit 1 requests voice, bit 2
requests [RAC3 movement](#rac3-movement-over-secure-udp) and bit 3 requests
[reliable team pings](#rac3-team-pings). Bit 10 requests [fair play observations](#fair-play-observations).
The hub needs none of these extensions. Old game servers can stop at the mod declaration.
The UDP offer, policy and chat byte stay unchanged. Absence of the following
TLS packet means no secure UDP. An ordinary UDP token never authorizes voice.

| ID | Server to game over authenticated TLS | Body, big-endian |
|---|---|---|
| 20 | SECURE_UDP after LOGGED_IN | version u8 = 1, negotiated bits u32, session u32, UDP port u32, generation u32, 32 client-to-server key bytes, 32 server-to-client key bytes |
| 21 | VOICE_ROSTER following ROSTER or a phase change | revision u32, mode u8 (0 staging, 1 individual, 2 team), count u8, then count pairs of session u32 and eligibility u8 (0 or 1) |

Voice requires chat and a card. Named lobby rooms use flat voice with mode 0.
A party has its own voice roster.
Missing sessions have no voice. Compare both rosters by session. Discard old revisions at
both ends, including queued speech. Staging is party-wide. Individual matches require all
local seats. In team matches all locals must be assigned to the same known team. The first
local represents the shared microphone. No enemy proximity audio is sent.

Keys are fresh independent random values on each authenticated connection including a
resume. The 22-byte header below is the associated data for ChaCha20-Poly1305. All fields
are big-endian. Ciphertext follows it and ends with the 16-byte tag.

| Offset | Field |
|---|---|
| 0 | magic u32 0xd5524143 |
| 4 | version u8 = 1, kind u8 |
| 6 | receiving session on downlink or sending session on uplink, u32 |
| 10 | generation u32 |
| 14 | sequence u64, 1 through 2^63 − 1 |

The nonce is kind as u32 followed by the sequence as u64. Each direction and kind has
its own counter and 64-packet replay window. Commit a sequence only after authentication.
Keep counters across device changes, party changes, rebinds and voice off/on. Stop at
exhaustion. Only a fresh key starts a new counter. The relay authenticates, checks the
audience and encrypts separately for each listener. The server can hear the stream in
principle. It neither decodes nor records it.

| Kind | Uplink plaintext | Downlink plaintext |
|---|---|---|
| 0 BIND | listen u8 (0 off, 1 on) | acknowledged uplink sequence u64 |
| 1 VOICE | revision u32, source frame u32, 1–350 Opus bytes | server-stamped source session u32, then the uplink body |
| 2 RELAY_STATE | movement or probe | stamped movement or probe reply |
| 3 STATUS | unused | code u8, 1 waiting or 2 server-muted |
| 4 INPUT | 16–420 bytes, one message of a [campaign's](deadlocked.md#campaign-together) channel 40 | server-stamped source session u32, then the message |

Only a strictly newer authenticated bind moves the endpoint. Bind to the TLS peer address
at the offered port and renew every two seconds. Listening expires after six seconds.
Audio requires a recent acknowledgement and never uses TCP. The datagram ceiling is
1200 bytes, with a voice limit of 400 including the stamped source and tag. Allow at most
30 voice frames per sliding second per sender. Four speakers share an audience. A slot expires
after 400 ms of quiet. A fifth speaker takes the longest uninterrupted turn's slot
(lowest index breaks ties). A displaced speaker must pause before preempting again.

Operators can set `VOICE_MUTED_KEYS` and `VOICE_MUTED_DEVICES` to comma-separated account
public keys and scoped installation identifiers. They apply at login. A session mute
disables sending independently of listening or chat. Session statistics count authenticated drops by reason.
The voice loop omits individual delivery logs.

## RAC3 movement over secure UDP

The low three bits of the [game mask](#rac3-packet-and-capability-table) request
secure datagrams, voice and movement. Packet 20 must grant both secure datagrams and
movement (mask 5) on the authenticated game connection. Movement works with voice
off and without a chat subscription. Without this negotiation use the ordinary TCP
RELAY (7), accepting both the original kind 1 and typed kind 10. The old token-based
STATE and DATA follow host routing and never carry this peer stream.

| Carrier | Direction | Body in network order, excluding the packet ID or secure envelope |
|---|---|---|
| TLS 23 STATE_GENERATION | server to game | party generation u32 |
| TLS 22 RELAY_STATE or secure kind 2 | either | party generation u32, source sequence u32, destination or source session u32, typed relay bytes |
| Secure kind 2, exactly 8 bytes | game to server | probe serial u32, last server challenge u32 (initially zero) |
| Secure kind 2, exactly 8 bytes | server to game | echoed probe serial u32, new nonzero challenge u32 |

**Eligibility.** Only a validated `10, flags, 2, 9` prefix (four u8 values) and the
game's unmodified little-endian compressed pad qualify. Accept only flags 0 and
0x80. The 1200-byte datagram includes a 22-byte header, a 16-byte tag and the
12-byte movement prefix, leaving 1150 bytes for the typed relay. Do not fragment
UDP. Unknown formats, other channels, forced reliability and oversized sends stay
on the ordinary TCP path, subject to its normal validation and limits.

**Authority.** The server verifies the binding on UDP. Both carriers share the
sender's rate budgets, active RAC3 party, generation, target, map, payload and
local-seat checks. Only accepted samples advance the source window. Target zero
reaches all other admitted members. A session ID selects that peer even when
neither peer hosts. The server replaces the target with the authenticated sender's
session and protects each downlink separately. A client without the extension
receives TCP 7, typed if it advertised RELAY_KINDS and kind 1 otherwise.
With the extension the sender also preserves flags on ordinary TCP 7 sends that
fit the typed format. The server strips them for legacy recipients only after
classifying the frame so forced-reliable movement stays reliable in the outbox.

**Health.** The network worker renews BIND every two seconds, including during
loads. The client checks the authenticated acknowledgement against its latest
BIND sequence within two seconds. A binding expires after six seconds. While bound,
send a probe every 500 ms. On a round trip of 400 ms or more, or after two probes
without a reply, wait up to 1000 ms for the reply before the next one, so a slow link
keeps UDP. A reply to the current probe within 1000 ms permits
uplink UDP for two seconds from probe transmission. The server requires its
single-use challenge back from the same endpoint within two seconds and times
downlink eligibility from the challenge's issue. An endpoint change clears that
proof. Renewal of BIND alone cannot sustain movement. Without repeats, a failed
local write or expired proof selects TCP 22 on that leg. With repeats, the server
can keep trying a previously proven path for up to ten seconds after the challenge
while the bind stays fresh. [Unanswered movement](#repeated-movement) also travels
over TCP. The other leg and every other recipient
make independent decisions. Keep probing to recover. No switch affects audio
reliability or moves reliable game events to UDP.

**Ordering.** TLS announces a nonzero generation at match start and rotates it on
membership changes, migration or a session returning. Zero disables movement
relays in staging. This generation is separate from the connection key generation.
A send with no recipient succeeds without advancing the movement window.
The sender increments one wrapping u32 across both seats and transports, including
zero on wrap. Both server and receiver filter by generation and source session
with a 64-sequence window and require forward progress per local seat, using
modulo-32-bit subtraction with a strict half-range limit. A delayed sample for
seat 1 may follow seat 0 without replacing newer input for either. The game's
own byte sequence and the secure envelope's per-kind counters are independent.

The game drains both paths through the usual relay queue and sender checks.
Without repeats, a new generation invalidates old queued movement. The UDP reader retains at most
256 samples for less than 500 ms during stalls. State cannot consume or cancel a
wide companion. Between a host's two reliable halves, skip delayed host movement
for older receivers that cannot distinguish it from the next TCP 7 record.

### Repeated movement

When packet 20 also grants EXT_STATE_REPEAT, both sides send movement over UDP in bundles. A bundle
is a secure kind 2 body that starts with a zero, which is never a generation:

| Field | Type |
|---|---|
| zero | u32 |
| number of acks, 0 to 24 | u8 |
| each ack: source session, generation, sequence | u32, u32, u32 |
| each sample, oldest first, at least one: length, then the movement body above | u16, bytes |

A body is at most 1162 bytes. A malformed bundle is dropped whole.

**Acks.** An ack says that this sample and all before it from that source were handled. The server
handles a sample even if its rules refuse it. A client names the source session. The server sends
one ack with source 0, for the client's own movement, or none before the first.

**Repeats.** Each datagram with a new sample also carries the ones that were not confirmed: up to 32
in total, no older than 500 ms. The oldest go first when they do not fit. A downlink bundle may
have the movement of several sources. In parties of more than 8 the server waits up to 4 ms for more to join it. A sample too big for a bundle goes alone, in the plain form.
A repeated sample costs no extra frame credit and counts as no drop. The bundle still uses one
[datagram credit](limits.md#relayed-frames). On a long way most repeats are waste, so those
older than 160 ms draw from a [budget](limits.md#relayed-frames) of the receiver. Past it the oldest stay out.

**Generations.** A join, leave, return or new host loses no movement. Samples keep their generation,
and an older one of the same match counts until its source sends one of a newer generation. A client
gets only generations it was told. Clients without the extension get only the current one.

**TCP.** Samples over TCP 22 count as handled too. When a leg's UDP path is lost, the unconfirmed
samples go once over TCP, in order. When it is back, the next bundle has those that are still
unconfirmed, as it may overtake them. Samples also go over TCP when no newer ack
has arrived for 250 ms, even if the server is still trying UDP.

**Events.** Copies of some reliable events travel in the bundles too, so a lost TCP segment does not
hold them up: channels 0, 1, 3, 14 and 15, and hit claims. The event itself goes over TCP as ever.
The game takes the first of the two and drops the other. A copy never goes over TCP 22 and never to a game without repeats.
Copies have a rate of their own, and those of one moment share a datagram.

**Parts.** A movement packet has four ticks of input, so its first tick is already late when the
packet is full. So the ticks go out as they come: parts with the first one, two and three, then the
whole packet. A part is a sample of its own with the same layout and number (byte 0x16 of the
message). In byte 0x17 its bits 0x0C are 0x08, and the top bits tell the ticks: 0x40 one, 0x80 or
0xC0 three, else two. A newer sample of the same number and player replaces a part that waits for
its ack, unless the part has a full state (bit 0x01), which no other has.

A part with one or three ticks and no full state is spare: it only saves a tick of waiting. It goes
only while one way, UDP or TCP, carries the movement and the line has room. The long form
sends spare parts in parties of up to eight players. The short form sends them for
[wanted players](#short-movement) in parties of any size. The state goes with the part of two ticks then. The server sends parts only to
games with repeats and takes them only as stamped movement: a part in packet 7 is refused. Fair play
and reports count a part as movement, so one whose whole packet never follows hides nothing.

**Crowded lines.** The server decides for each recipient how much its line gets, by all acks of it
together. Acks that all take 100 ms more than the best one, for a second, tell a line that fills up.
An ack of a packet the server already gave up counts too: it took at least as long as the next one is old.
It gets less in two steps:

1. No spare parts, and packets older than 160 ms are not repeated.
2. If the acks are still late two seconds later: whole packets and full states alone, each sent once.

After 10 seconds it goes one step back. When it fills up again soon after, that takes twice as long,
up to 160 seconds. A sample that is not sent again is lost like any other: the next one goes on
without it.

### Short movement

When packet 20 also grants EXT_STATE_COMPACT, a game may write its bundles in a short form, and the
server writes its own that way. The rules above stay. Seats are the [party's](#party-opcodes) slots,
one byte each, and numbers are cut to their low bits. The reader takes the number nearest to the
newest it knows. A client's bundle:

| Field | Type |
|---|---|
| zero | u32 |
| 0x81 | u8 |
| the generation the acks are for, low byte | u8 |
| wanted: a bit for each seat | u32 |
| acked: a bit for each seat, 24 at most | u32 |
| for each acked seat, lowest first: the sequence, low half | u16 |
| each sample, at least one: length, then the seat it is for (255 everybody), generation, sequence, flags and channel, then the message | u16, u8, u8, u16, u8, u8, bytes |

The server's bundle:

| Field | Type |
|---|---|
| zero | u32 |
| 0x82 | u8 |
| the ack for the client's own movement: generation, 1 or 0 for none, sequence | u8, u8, u16 |
| each sample as above, with the seat it comes from | |

**Wanted players.** A game names the players that matter to it now: near, in view, fighting it or
carrying something. Their parts come as they are made, in parties of any size, and the others' only
as whole packets, 15 a second, which hold every tick. A part that ends in a full state goes to
everybody. A list counts for one second. After that everybody is wanted.

**Sent again.** TCP loses what was on its way when it breaks. So both ends count the RELAY packets
(7, not 22) they send and receive, over all connections of a session. [RESUME](#party-opcodes) and
the `UDP` answer say how many arrived, and counting goes on from there. The sender then sends the
later ones again, in order and before anything newer. The server starts after `INFO` and `SLOTS`.
Not sent again: channels 0, 3, 9, 13, 14, 15 and 19 (movement, vehicles, hit claims, shots, knockback
and the talking flag). Every other frame is, also a request for all objects (kind 8), as the game
makes some of those only once. What came for a player who was away counts as not arrived. Each end has a
[limit](limits.md#relayed-frames) for what it keeps.

**Hit claims.** Channel 13 is the port's own. The shooter's game tells the target's game what it hit
with a bullet, the shotgun, the lava gun or the wrench. It is sent to the target's session alone.

| Offset | Type | Field |
|---|---|---|
| 0, 1 | u8, u8 | target's slot, shooter's slot |
| 2 | u8 | weapon: 1 bullet, 2 shotgun, 7 lava, 10 wrench |
| 3 | u8 | bits: 1 it pushes, 2 it hit the vehicle the target rides in |
| 4 | u8, u8, u16 | the game's kind of damage |
| 8 | u32 | the shooter's own count |
| 12 | u32 | damage flags |
| 16, 20 | f32, f32 | damage (at most 15, or 100 on a vehicle), power |
| 24 | f32 x 4 | push |
| 40 | f32 x 3 | where the shooter saw the target |

## RAC3 team pings

A game HELLO with CLIENT_CHAT and extension bit 3 (8) requests reliable PING (TCP id 24).
After ROSTER, a five-byte PING from the server advertises support and carries
a big-endian generation u32 and settings level u8. Zero disables markers. A new
match, host, membership, team or map retires the old generation. This exchange
is independent of UDP setup. Clients without this bit receive no PING frames.

A request is exactly 12 bytes, in network order. It contains generation u32,
nonzero marker id u8, flags u8 and x, y, z as three u16 values in 1/32 world
units (0 through 32768 inclusive). Flags bits 0-1 select Go, Enemy, Help or
Item. Bit 2 cancels and bits 3-7 select the local player. The server prepends
the session u32 and echoes accepted markers to all eligible teammates including
the sender. One shared display requires all seats on the same team. Individual
deathmatch, staging, missing seats and other parties have no audience.

Only the owning local player can cancel an id. A new tap within one world unit
of a live point also cancels it even before its echo. The server sends the
original id, kind and position on cancel. Each local player may create one
marker per second and keep three for six seconds. Cancellation does not refund
the second. Recipients expire markers locally and may mute pings independently.

## Operator link and telemetry

Packet 26 is TLS-only. `AdminOpcode` lists its opcodes, and each message is one record under
`net/packets/model/` in `:common`, named in the table below. No game
client can send this packet on a player link. A region appends an extension mask u32,
version string and optional private official-region credential string to REGISTER after
the server name. HUB REGISTERED optionally appends the accepted mask u32 after the id.
An absent mask disables extensions in both directions. Bit 0 (`TELEMETRY_V1`, 1) enables
reports. Bit 1 (`ACTIONS`, 2) opts into actions independently of the official flag.
Bit 2 (`GAME_ACTIONS`, 4) requires both operator actions and an authenticated
official registration. It permits submission of game actions for this server.
Bit 3 (`TRUST_SCORES`, 8) opts an official managed region into trust updates.
Bit 4 (`UI_DESCRIPTIONS`, 16) permits a single public menu publication per
registration, including third-party regions without action consent. Bit 12
(4096) negotiates [public discovery metadata](lobby.md#server-browser).
Bit 13 (8192) negotiates [name snapshots](#name-snapshot-transfer) on this
registration link, independently of game HELLO extensions.

| Opcode | Name | Direction and payload |
|---|---|---|
| 0 | BEGIN | API to hub, empty on a fresh TLS channel |
| 1 | CHALLENGE | Hub to API, string of 32 random bytes encoded in lower-case hex |
| 2 | PROOF | API to hub, raw Ed25519 public key and signature strings, 64 and 128 hex digits. Sign UTF-8 `openrac-admin-v1:` followed by the challenge string |
| 3 | READY | Hub to API after verifying the one-use proof against ADMIN_KEYS on the original channel before the hello deadline. Network key string (64 lowercase hex digits), then capabilities u8 |
| 4 | SNAPSHOT | API to hub, last observed event sequence i64 |
| 5 | COMMAND | API to hub, compressed `AdminCommand` |
| 6 | RESPONSE | Hub to API, compressed `NetworkSnapshot`, `PlayerDirectory`, `AdminReply`, `SocialReply`, `UiMenus` or `WebReply` in request order |
| 7 | REPORT | Region to hub, compressed `ServerReport` after negotiation, normally alongside STATUS |
| 8 | APPLY | Hub to opted-in game server, compressed `AdminCommand` |
| 9 | ACK | Game server to hub, compressed `AdminReply` matching the pending request on that link |
| 10 | DIRECTORY | API to memory hub, empty. Returns only public profile fields and signed identity log |
| 11 | GAME | Region to hub, compressed `GameAction` with request UUID, actor and target ids and ranks, room, operation, duration, reason, private enforcement subject, evidence and local decision |
| 12 | SOCIAL | Authenticated API to hub, `SocialRequest` with operation, id, revision, member, offset and limit. `SocialReply` contains result, clans, recoveries and mirrors. |
| 13 | MENUS | Negotiated region to hub, `UiMenus` with items and truncated. API to hub, `UiMenuRequest` with boot and server. Hub returns the cached `UiMenus` on RESPONSE. |
| 14 | WEB | Authenticated API to primary hub, compressed `WebRequest`. One `WebReply` on RESPONSE. |
| 15 | REMOVE_NAME | Authenticated API to hub, compressed `NameRemoval`: account number, current name and public reason. One `AdminReply` on RESPONSE. See [operator command](player-keys.md#require-a-new-name) |

READY mask 1 enables REMOVE_NAME. Mask 2 enables the trusted source address
in the WEB `value` field for INVITE, ACCEPT, REMOVE, UNBLOCK and LEAVE only.
The current hub sends both (3). The API accepts older replies with only
the key, only a flags byte or neither. It uses only advertised operations
and needs the key for launcher sign-in. Missing social addresses share a
[write budget](SOCIAL_HOMES.md#request-budgets).

The API supplies `operation`, authenticated `account` (zero for anonymous),
`peer`, `value` and `proof`. CHECK, REGISTER, RENAME and DELETE run at the
directory writer. RENAME and DELETE carry `sessionHash:verifierDigest:oldName`
in proof. The verifier digest is empty for a rename. For deletion it is
the lowercase SHA-256 of the verified bcrypt string. PostgreSQL validates
the current session, name, verifier and staff protection in the hub write.
PASSWORD updates the memory hub's binding verifier.
SIGNED_IN records a verified login against the matching memory verifier.
REGISTER, PASSWORD and SIGNED_IN send bcrypt hashes as proof. The hub
policy carries retained reservation ids for memory mode only. RETAIN
protects an unbound account during a grant or ban until the policy
arrives. Regions never receive that list. START and POLL carry the digest of the origin, poll id
and token. START value is `code:networkDigest:origin`. The API computes
lowercase HMAC-SHA256 over UTF-8
`openrac-web-network-v1:code:network` with the 32 raw bytes from READY.
Network is `IpPrefix.network` at /24 for IPv4 or /64 for IPv6.
Only the digest of the browser network goes into START. The hub generates
the key at startup and shares it only after API authentication over TLS.
The launcher uses the separate
[IDENTITY exchange](player-keys.md#website-sign-in). HOME and CLANS fetch
the player's private home and public clan rosters respectively. INVITE,
ACCEPT, REMOVE, UNBLOCK and LEAVE mutate local social state. Only a trusted
API may supply the acting account. The reply carries result, account,
devices, friends, blocks and clans as applicable.

A policy grant carries a stable scope, account, role and `expires` in Unix
milliseconds (missing or zero for permanent grants). An empty staff scope
selects official regions. The hub sends a region only its applicable grants.
A new policy replaces the active grant list. Each region checks deadlines
locally. GAME also carries LOCAL_AUDIT for accepted region-only decisions.
This operation is absent from all player permission masks.

The game publishes at most 16 menus, including the packaged fallback when
used. Each entry has family, source, validation, revision and public JSON.
Only validated descriptions reach HTTP. The private server block stays
on the game server. The hub accepts at most 4 MiB per publication.
A NOTICE command includes notice.kind, notice.text and notice.action plus
the legacy message field.

Each compressed message is UTF-8 JSON in one zlib stream. Every frame repeats the packet id
and opcode followed by a u32 count of compressed bytes remaining including this fragment,
then exactly min(60000, remaining) bytes. Fragments are contiguous. Both compressed and
inflated messages are bounded at 16 KiB for GAME, 1 MiB for reports and commands
and 40 MiB for the API reader.
The hub allows 24 frames/s with burst 48 and one report/s with burst two, independently per
link. Malformed packets, wrong roles and interleaved fragments close the channel.

- `ServerReport` includes uptime seconds, system load, drain state, sessions, rooms and up to
  512 interval events. ROOM COMPLETED carries an optional match object with game, map,
  mode, durationMillis and the list of participating accounts and names. `ServerMember` covers account, key, session, IP, version, build, disc,
  mod set, room, start times, RTT, jitter, transport, relay, drops, integrity, voice,
  chat, pings and resume state. `ServerRoom` includes validated map and mode where available,
  host session, generation, state, capacity, description and base64 advert. Wire times are
  Unix milliseconds. A `NetworkSnapshot` includes a hub boot id, registrations, logins and events.
- `AdminCommand` fields are request, action, server, room, session, message and policy. KICK
  and CLOSE address a current party, NOTICE uses UI NOTICE and DRAIN refuses new hosts.
  POLICY replaces settings and enforcement rules. Subject digests use SHA-256 over UTF-8
  `ACCOUNT:` plus decimal id, `PLAYER_KEY:` plus root, `DEVICE:` plus install id,
  `IP:` plus numeric address or `IP_PREFIX:` plus canonical CIDR. The hub projects
  scoped grants and rules onto the corresponding registration before sending them.
  Managed regions also receive `protections`, a map from account digest to
  minimum protected rank. This limits sanctions without creating grants.
  Keep the policy private. It includes operator labels and reasons used for
  sanction notices. Account passwords stay at the hub.
- An integrity event or flag may include `resultId`, the UUID from RESULTS
  START. The hub discards this link from unofficial registrations.
- Bit 3 (`TRUST_SCORES`, 8) requires an official region with ACTIONS.
  The API sends a TRUST command with the server id and a scores object containing
  the hub boot, expiry in UTC milliseconds and account-to-score values. The hub
  checks the registration and boot. The region discards scores with the link.
- A `NetworkSnapshot` also carries up to 32 pending game submissions. The hub supplies
  the authenticated registration id and scope. The API commits each request
  and its audit once, then returns GAME_RESULT with the request UUID in room,
  the actor session and the result code in message. Regions may retry the same
  UUID on a lost response. The region checks current membership and authority
  again before applying a delayed kick.
- On the authenticated API-to-hub link only, POLICY may use the existing message string
  for comma-separated `issuer=publicKey@deadline` records. The deadline is Unix milliseconds.
  The API supplies only fresh, unexcepted signed lists. Hubs accept an empty legacy message,
  which grants no official publication. Older hubs ignore the field. The hub clears it before
  forwarding policy. See [official publication](ban-lists.md#official-hub-publication).
- `AdminReply` includes request and result. Policy broadcasts normally use request zero and
  need no per-region reply. An official hub uses a nonzero request for publication and waits
  for ACK OK for the latest policy before listing the region. Other actions time out after
  three seconds. Only the owning active
  TLS registration can acknowledge them. Clients continue to use KICKED, END, UI NOTICE
  and existing admission errors without negotiating ADMIN.

## Signed RAC3 results

Packet 25 (`RESULTS`) runs on the authenticated TCP links. The HELLO extension
word uses bit 4 (`EXT_RESULTS = 16`). Older clients can omit the word or this bit.
Older servers can ignore it. Reports require a server-issued START. A hub appends
the optional schema byte 1 to `HUB REGISTERED` after the listing id and any negotiated admin mask to invite
uploads. A game server waits for this byte before draining its hub queue.
Both forms of REGISTERED remain valid. The original room relay and the layouts
of `STATS` and `HUB RESULT` are unchanged.

All multi-byte fields below are big-endian. Each packet starts with id 25 and an
opcode byte. UUIDs occupy 16 bytes in network order. The fields in this table
follow the opcode, without padding.

| Opcode | Direction | Payload in order |
|---|---|---|
| 0 START | game server → member | match UUID, party host epoch i32, host session i32, width u8, last accepted sequence i32 |
| 1 CHECKPOINT | host → game server | match UUID, epoch i32, sequence i32, observation |
| 2 FINAL | host → game server | same layout as CHECKPOINT |
| 3 SIGNED_RESULT | game server → players or hub, player → hub | complete signed envelope, at most 2048 bytes |
| 4 ACK | player or hub → sender | receipt u8, exact trailing signature of the delivered envelope (64 bytes) |
| 5 INDEX | hub or game server → client | schema u8 (1), verified ladder reads available |

[Deadlocked's observations and envelopes](deadlocked.md#results) differ. In Up Your Arsenal's an
observation holds width u8, reason u8, objective winner i32, blue and red
captures u16 each, then exactly one score per game slot in ascending order.
A score is kills, deaths and suicides as three u16 values followed by three
mode-specific u8 values. Width is at least eight, including empty slots.
The host increments the sequence within its epoch. It samples live mode tables
every 10 seconds after heroes load. A checkpoint uses reason 0, winner −1 and
zero captures.

For FINAL, `func_L39_00670C50` broadcasts reliable channel 5 command 0x82.
In the 0x68-byte little-endian payload after class 2 and channel 5, reason
is at +0, command at +0x0c, captures at +0x0e and +0x10, and winner at +0x1c.
The eight kill/death pairs begin at +0x20, suicides at +0x40 and the other
columns at +0x50, +0x58 and +0x60. The wide companion precedes the broadcast
and has the same five arrays for slots 8 and up. The host sends FINAL after
the pair. The game server compares the entire observation with the accepted
broadcast before using it. The report contains no player identities.

### SIGNED_RESULT schema 1

The Ed25519 signature covers the concatenation below, in order. Fixed ASCII
and raw bytes have no length prefix. Only the domain ends in a zero byte.

1. ASCII `OpenRAC/SIGNED_RESULT`, zero byte, schema u8 (1), match UUID v4,
   raw 32-byte server identity public key, ASCII `rac3-60-1`.
2. Map u8, mode u8 (0 siege, 1 capture the flag, 2 deathmatch), settings
   rule word i32, individual deathmatch u8 (0 or 1), frag or capture limit
   u8, start and end i64 (Unix milliseconds).
3. Host count u8, then each host epoch i32 and console index u8 in election order.
4. End reason u8 (0 partial, 1 through 5 retail final), blue and red captures
   u16 each, winning side i8 (−1 draw or partial), starting player count u8.
5. For each starting slot in strictly increasing order, slot u8, console index
   u8, local ordinal u8, team i8 (−1 individual), account i64, raw 32-byte
   public account root, played milliseconds i32, participation u8 and score.
   Participation is 0 present, 1 left, 2 kicked or 3 away. A guest or second
   local player has account zero and an all-zero root. Individual winners use
   game slots. Neither the console index nor the slot is a session id.
6. Append the 64-byte signature. No display names, device credentials, session
   secrets, addresses, career data or arbitrary relay bytes are included.

A player acknowledges after saving the exact bytes under the card directory
as `results/<SHA-256 of envelope>.signed`. A logged-in participant can submit
the same bytes to the hub, which performs the same checks as for a server
upload. The port forwards a copy when the hub has announced INDEX. Receipt
values are 0 stored, 1 duplicate, 2 rejected, 3 conflict, 4 deleted and
5 untrusted. A receipt only applies to the signature and destination it names.

### Medius reads

The hub is the default index. A direct or catalog connection can read the
game server's local index. Without INDEX, legacy hub reads and writes still
work. With INDEX the port ignores client ladder writes and bypasses the last
written row. `func_00196E38` receives the requested id at +0x1c and 100 i32
values at +0x20. Columns 0 through 8 hold points, completed games, wins,
kills, deaths, suicides, kills minus suicides, partials and played seconds.
Other columns are zero. Page entries use +0x1c position, +0x20 sorted value,
+0x24 account, +0x28 name and +0x1d4 EndOfList, including an empty last
entry for a missing or timed-out page. Position replies contain position
and total at +0x1c and +0x20. The port gives up at 4500 ms before the game's
5000 ms wait. Career bytes stay cosmetic and never enter the index.

## Room policy and moderation

The game requests bit 5 (32) of the **extension word** and the existing chat
capability. The game server confirms with bit 1 (2) in the final offer byte.
Bit 2 (4) means channel authentication is pending. A missing extension or reply
bit selects the v1 packets. Offers to old clients retain their previous layout.
A locked server requires negotiation. A client with a password or private policy
fails closed if the connection lacks either negotiation or TLS.

All fields below follow the PARTY opcode. Integers are big-endian. Strings have
a signed 16-bit UTF-8 byte length, with -1 for empty. `schema` is u8 1. `game`
means schema, family string (`rac3-60-1` or `rac4-60-1`, that of the client's own game, or `rac4-coop-1` for a [campaign](deadlocked.md#campaign-together)), local player count u8 (1 or 2).
`keys` means u8 count up to 64, followed by that many distinct 64-character
lowercase public key strings. Passwords are strings of up to 32 bytes.
Private lists and passwords travel directly to the region over TLS. Neither
the Medius advert nor the public suffix contains credentials or device ids.

| PARTY | Direction | Payload |
|---|---|---|
| 17 CREATE2 | C→S | game, requested capacity u8, title string (up to 64 bytes), flags u8, platforms u8, inputs u8, blocked keys, allowed keys, [negotiated settings](#game-administration), password |
| 18 JOIN2 | C→S | game, route u8 (0 direct, 1 FIND, 2 invitation), code string (empty only for FIND), revision i32 (0 without a listing), password |
| 19 LIST2 | C→S | game |
| 19 LIST2 | S→C | schema, count u8, then one v1 LIST row including its length-prefixed advert and one public suffix per row |
| 20 CHANNEL2 | C→S | schema, channel password |
| 20 CHANNEL2 | S→C | result u8, 0 for success or ERROR number plus one |
| 21 RESERVED | S→C | random 64-bit token |
| 21 RESERVED | C→S | schema and the same eight bytes while the JOIN is pending |
| 22 ACTION | C→S | operation u8, target session i32, duration in seconds i32 (1 to 604800), reason string (1 to 128 bytes), report references only for operation 6 |
| 23 RECEIPT | S→C | operation u8, accepted u8 (0 or 1) |
| 24 EVIDENCE | S→C | sender session i32, CHAT2 message i32, evidence id i64, 32 raw digest bytes |
| 25 ROLES | S→C | count u8, then session i32, available operation bits u16 and public contact key string per member. [Extended roles](#game-administration) add fields |

The public suffix contains revision i32, flags u8, phase u8 (0 staging, 1
started), reserved seats u8, platforms u8, inputs u8, host RTT i16, estimated
RTT i16 and the current host's contact key string. The preceding v1 capacity
is the effective player limit. A reservation covers both local seats when
required. Full includes reservations and the requesting console's player count.
A change of host or phase invalidates the displayed revision. The first five
flag bits mean locked, full, voice, hidden and trusted-only. The optional
sixth bit is the [Quick Match preference](#quick-match-preference), the seventh an [open match](#late-joins). CREATE2 accepts
voice, hidden and trusted-only. The server computes the first two. Trusted-only
requires an authenticated account meeting the region's configured score. Each mask uses the corresponding
CARD enum as its bit index. A card change is checked against active restrictions.

TIME retains the v1 pair of i64 timestamps. On negotiated connections the server
appends eight random bytes. The client replies with TIME(i64 -1, those bytes).
The server accepts the latest challenge once within ten seconds. Estimates add
the viewer and host round trips in milliseconds. A sample older than fifteen
seconds or an unavailable estimate is -1.

If the game client advertises both EXT_FILTERS and EXT_SCORE_PING, a TIME
reply in a party may also contain a u8 count followed by that many pairs
of i32 session id and u16 round trip in milliseconds, after the challenge.
Each console appears once, with at most 24 records. Values run from 0 to
10000. The value 65535 clears a missing or expired sample. These measurements
are to the game server. The client echoes only the eight challenge bytes.
Servers without this extension continue to return their usual TIME reply.

A slot is held for 20 seconds. Confirmation rechecks the identity, policy,
occupancy, phase, client width and card under the membership lock before INFO
and SLOTS. FIND skips locked and hidden games. JOIN2 route 2 follows the
same rules as a direct code. A single-use [INVITE grant](lobby.md) can
satisfy the password and visibility checks. RESUME requires the original token
and policy eligibility on the same trusted peer. A returning seat keeps its earlier password grant and
can rejoin its own running match. A new connection to a locked city still
needs CHANNEL2. A versioned game with every member away closes after two minutes.

A blocked user gets the
ordinary unavailable response. The port returns Medius InvalidPassword (-978)
and maps refusals through the native join context used by `func_L39_006D34D8`.
Full, started and filtered set net+0x634 to 1, 4 and 3 and select messages
0x32, 0x31 and 0x33 respectively. Wrong passwords use 0x0A. Rate and transport
errors use 1. Other unavailable joins use 0x28.

Operation bits 0 through 8 select kick, text mute, voice mute, key ban, device
ban, network ban, report, delegate and revoke. The mask describes the current
viewer. Both the region and administration service recheck authority. Local
host blocks and invitations to the next game's allow list use the public keys.

EVIDENCE precedes CHAT2, a delivered whisper or a replayed line. PARTY ACTION
6 carries a u8 count up to 20 and that many (i64 id, 32 digest bytes) pairs
for displayed messages from the target. This quick report also works on a
GAME_ADMIN link. The digest is SHA-256 of the ASCII standard Base64 of the
original CHAT2 or WHISPER frame, including packet id and excluding TCP length.
For a replay the receipt identifies the original CHAT2. Filtering
and localization happen afterward. The region matches the recipient, sender,
id and digest against a two-minute ledger. JOINED, HOST_CHANGED and STATE events
encode the PARTY opcode, session i32 and slot, epoch or phase i32. These records may fill
remaining space for up to 60 seconds. The ledger and submitted evidence each
have a 10 KiB budget per recipient. Submitted evidence is a limited exception
to ordinary chat privacy and expires after 90 days. Audit records are permanent.
No voice sample is submitted.

## Game administration

A game client requests EXT_ADMIN (256) together with CLIENT_CHAT and EXT_FILTERS
over TLS. The server answers HELLO with the session i32 followed by schema u8
1, minimum relay protocol u16 and maximum u16. Default bounds are 0 and 65535.
A successful resume repeats this layout. Without this trailer the client uses
the base policy formats. These fields apply only when negotiated.

* CREATE2 inserts maximum ping u16 (0 to 2000 ms), voice u8 (0 off, 1 normal,
  2 team) and remove-idle u8 (0 or 1) before the password. A nonzero voice mode
  requires the voice flag.
* LIST2 and INVITE 4 append seven bytes after the host key. The two leading
  u8 values are the host platform and input (both 255 if private). The four
  CREATE2 bytes follow, then a denial u8. Values 1–5 mean trust, platform,
  input, pending latency and excessive latency. Values 6 and 7 indicate a relay
  protocol or width mismatch, 8 and 9 another disc or build in a
  [campaign's room](deadlocked.md#campaign-together). Zero allows admission subject to final checks.
  Sessions with [custom maps](#custom-maps) get one more u16 behind it.
* ROLES appends a role u8 to each member, then one issuer string and a creator
  mute flag u8 after the entire list. Role codes are player 0, host 1,
  creator 2, admin 3, owner 4 and moderator 5. A moderator ranks above a
  creator and below an admin. Compare named roles, never their byte values.
  Only a viewer advertising EXT_MODERATOR (4096) with EXT_ADMIN sees 5.
  Every older extended reader receives 0 for that member. No new trailer,
  schema change or permission bit is needed. Permission bits 9–11 add rename,
  team and address ban. The game reads up to 64 roles in a negotiated lobby. The base
  reader receives at most 32, including the viewer. The server rechecks each
  action against the current member and policy.

A new ROLES replaces the previous list, including after an online appointment,
scope change, expiry or revocation. Each u16 is the viewer's allowed operations
against that member. Bits 0 through 8 are kick, mute chat, mute voice, ban key,
ban installation, ban network, report, grant and revoke. The maximum extended
mask is 4095, the base mask 511. A moderator can receive bits 0–4 against a
lower rank and bit 6 against any other member. Missing identities and game state
can remove bits. A moderator can read reports (28 1) and details (28 10).
Moderator restrictions accept 10, 60, 1440 or 10080 minutes. Zero means
permanent and is refused, as is 43200. A kick uses zero. PARTY ACTION
continues to count seconds.

ROLES, INVITE directory rows and LIST2 use the same contact key. It is the
verified public root for a signed player. A guest who completed the TLS login
gets a 64-character lowercase hexadecimal [block identifier](lobby.md).
A legacy session without either value sends an empty string. A contact key
alone never proves identity or grants permission.

### Commands and reports

The first byte after the packet id selects the operation. GAME_ADMIN is 28
on the game link. Only service links use 26 for ADMIN. A GAME_ADMIN 0 reply
contains success u8. Lists and details precede their receipt. Durations in
commands are i32 minutes chosen from 0, 10, 60, 1440, 10080 and 43200.
Reasons fit 128 UTF-8 bytes. The [operator guide](game-moderation.md) explains
which permissions and durations apply.

| Packet and operation | Direction | Fields |
|---|---|---|
| 28 0 | C→S | action u8, target session i32, duration, team u8 for action 10 only, reason string |
| 28 1–3 | C→S | reports, games or restrictions page u16 |
| 28 1–3 | S→C | page u16, more u8, count u8 up to 16 and rows below |
| 28 4 | C→S | case i32, accept u8 (0 dismiss, 1 accept) |
| 28 5 | C→S | game code string, reason string |
| 28 6 | C→S | broadcast string up to 256 bytes |
| 28 7–8 | C→S | edit or lift restriction id i32, duration, reason string |
| 28 9 | S→C | game code string, team u8 |
| 28 10 | C→S | case i32 |
| 28 10 | S→C | case, observer, subject and generation i32, slot u8, movement count u8 and ages u16, chat count u8 and lines, sample count u8 and samples |
| 28 11 | S→C | [Voice mute](game-moderation.md#voice-restrictions) remaining seconds i32, 0 lifted or −1 indefinite. With EXT_VOICE_MUTE and EXT_ADMIN this can arrive between HELLO and the UDP offer |
| 29 action | S→C | flags u8 (room 1, disconnect 2), seconds i32 (−1 permanent), author, reason and appeal strings. Action 12 closes a game |
| 31 0 | C→S | target i32, category u8, share u8, issuer string only if sharing, note string up to 256 bytes, evidence, generation i32, slot u8, sample count u8 and samples |
| 31 1 | C→S | generation i32, sender i32, slot u8 and one 20-byte sample with age zero |
| 31 2 | C→S | sender i32 and relay channel u8 |

Report rows contain case i32, reporter and player strings, category u8, note
string, accuracy percentage u8, chat count u8 and state flag u8. Game rows
contain code, host and description strings, players, capacity and close flag
as u8. Restriction rows contain id i32, kind u8, player, author and reason
strings, remaining seconds i32 and edit flag u8.

Category values in order are cheating, harassment, name, spam, idle and other
(0–5). Packet 31 evidence is a u8 count up to 20 followed by id i64, length
u16 and the original frame bytes per receipt. A detail line carries age i32
in milliseconds, length u16 and the original CHAT2 bytes. Up to 60 samples
of 20 bytes each may follow. The server checks delivery, generation, seat and
recent relay traffic. Only operation 0 creates a case and gets a 28 0 receipt.
See [review and retention](admin.md#report-evidence-and-retention).

### Name snapshot transfer

REGISTER and REGISTERED negotiate bit 8192. An empty HUB 8 requests a
fresh signed snapshot. Each HUB 8 response contains the log index i64,
total length i32 (1 to 64 MiB in bytes), offset i32 and the next 48 KiB
or the remaining bytes. UTF-8 lines end with the signed manifest. Verify
its index against the transfer and restore atomically before requesting
HUB 6 from that index. Without the bit, use HUB 6 from the start.

### Quick Match preference

HELLO extension 16384 and game offer bit 128 negotiate LIST2 flag 32
("suits you"). For a key under a day old or with trust below 50, the
server marks similar hosts. Other viewers can take any eligible game.
Only Quick Match prefers the marked rows. It refreshes every two seconds
and uses the best available fallback after eight seconds. Older servers
keep the immediate selection. Scores and account age stay on the server.

### Late joins

A player can join a match that already runs. The host opens it with `STATE_ADMITS_JOINS`. The
newcomer and every member need HELLO extension 131072 (`EXT_LATE_JOIN`). Everybody else gets
`MATCH_STARTED`. For a client with the extension, LIST2 flag 64 marks a running match that takes it.
Older clients never get this flag.

A newcomer takes the lowest slot nobody has used in this match. When there is none, it takes the
slot of the player who left first. A quick match picks a waiting room before a running match.

The newcomer loads the map, then asks the host for the match with `WORLD_REQUEST`. The host answers
with `WORLD` parts. A late player gets no result of its own in a rated match.

### Bots

A host can fill its game with bots. Every bot is another copy of the game that the host's console
runs without a picture. The server treats it as a member with these rules:

* The host needs HELLO extension 262144 (`EXT_BOTS`). When it opens or takes over a room, INVITE 5
  tells it how many bots the room may have (`MAX_BOTS`, 0 for none). It gets the same packet once after
  its login, so that its menus know.
* The host asks for one ticket a bot with INVITE 5. INVITE 6 brings the ticket, or an empty string
  when there is no place. A ticket works once, for two minutes, for that room.
* The bot answers its login challenge with ACCOUNT 10 and the ticket. The server picks its name.
  Then it asks for its place with INVITE 6 and joins like an invited player.
* A bot leaves when its owner leaves, and when a player needs its place. LIST2 counts its place as
  free. It never hosts, votes or resumes, and it can only enter its owner's room.
* A match that starts with bots gives no rated result, and a rated match takes no bots.
* The owner's console sends the movement of all its bots in one stream. Such a
  [bundle](#repeated-movement) has 255 for its number of acks and no acks. Each sample in it has its
  length u16, its bot's session u32 and then the movement body. The server's acks name the bot as
  the source.

## Custom maps

A server with `CUSTOM_MAPS=true` offers [maps that players made](custom-maps.md). Without the option
it sends nothing of this section. A game asks with HELLO extension 65536 and then sends no packet 32
before the server's OFFER. The server closes a connection that does.

Packet 32 starts with an opcode u8. Numbers are big endian. A *map number* is a u16 that the server
gives a file while it runs, from 1 up. 0 means a map of the disc.

| Opcode | Direction | Body |
|---|---|---|
| 0 OFFER | S→C | ticket 16 bytes, count u8, then for each map: number u16, SHA-256 32 bytes, size u32, base map u8 (40 to 49), name string, maker string |
| 1 ROOM_MAP | C→S | number u16 |
| 1 ROOM_MAP | S→C | party id i32, number u16 |
| 2 PROGRESS | C→S | number u16, state u8 |
| 3 MEMBER | S→C | session i32, state u8 |
| 4 GET | C→S | ticket 16 bytes, SHA-256 32 bytes, offset u32 |
| 5 DATA | S→C | offset u32, then 1 to 32768 bytes up to the end of the frame |
| 6 REFUSED | S→C | reason u8: 1 ticket, 2 no such map, 3 busy, 4 too fast |

*State*: 0 to 100 is the percent downloaded, 200 has the map, 201 failed. Any other value closes the
connection.

### The offer

The OFFER comes after the login, after the greeting where there is no login, and after CHANNEL2 on a
server with a password. It comes with count 0 too. A new one replaces it when the folder changes, and
after RESUME. It holds at most 64 maps, and always the one of the player's room, even when its file is
gone. The ticket is random and stays the same until the session ends. RESUME gives the old session's
ticket back.

### A room's map

The host sends ROOM_MAP in the lobby of its room, before settings with that map. The server takes it
when all of this is true:

- the number is on offer, and the room has no custom map yet;
- the match has not started;
- every member had an OFFER;
- the room's settings, if there are any, name the base map.

Then every member gets ROOM_MAP, the host too, and the room's revision changes. Otherwise the host
alone gets ROOM_MAP with the number the room already has, 0 for a map of the disc. Somebody who is not
the host gets ERROR `NOT_HOST`. The party id is one the server counts up, and nothing else uses it.

The room keeps the map until it ends, also after a change of host. The server drops settings with
another map than the base map.

A joiner and a returning player get ROOM_MAP right after INFO, with 0 too. In a room with a custom map
one MEMBER for each other member follows, then SLOTS. The creator gets none after its own INFO.

A game without the extension is refused with `INCOMPATIBLE` and the text `custom maps`. FIND and JOIN2
route 1 pass these rooms by. Rows of LIST2 and INVITE 4 end with one more u16, the room's map number,
for sessions that got an OFFER. Matches on a custom map are not ranked and raise no fair play flags.

### Progress

The server passes PROGRESS on as MEMBER to the other members when the state is new. It ignores
another map's number. Send one a second at most: [more is dropped](limits.md#the-game-server), and
counts as a strike.

### The download

GET is the first and only frame of a second TLS connection to the same port, without a HELLO. The
answer is DATA from the offset to the end of the file, and then the server closes the connection.
Nothing at all comes when the offset is the file's size. REFUSED closes the connection too. The server
ignores every frame after GET, and closes a GET without TLS.

A connection can close early, see the [limits](limits.md#map-downloads). The game then asks again from
the bytes it has. The download also ends when the session does or loses its connection. Any map of the
last OFFER can be downloaded, not only the room's.
