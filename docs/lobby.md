# Lobby rooms and live game discovery

## Configuration and privacy

Each online game has rooms of its own, as its players cannot join the other game's parties.
`LOBBY_ROOMS` sets the comma-separated names of Up Your Arsenal's in order. The default is Cities,
Siege, CTF, Deathmatch, New players, Clans, Trading, English, Deutsch, Español, Français, Italiano,
Polski and Late night. `DEADLOCKED_LOBBY_ROOMS` sets [Deadlocked's](deadlocked.md): DreadZone,
Conquest, CTF, Deathmatch, King of the Hill, Juggernaut, then the same ones from New players on. Blank, duplicate and invalid names are skipped. Each name fits
48 UTF-8 bytes. The fallback is Cities. Each room holds 64 players. When all are full,
the server opens a numbered lobby up to a total of 32 rooms.

On a first card or a return from a party, players rejoin their last room when possible,
otherwise the first free room. The server remembers up to 4096 recent player keys in memory.
Legacy chat uses only the first room. A full public room refuses further legacy arrivals.
Their 32-person roster window includes the viewer and the current sender. Room switches
remove the old chat and voice memberships before publishing the new ones.

Only public lobby lines enter the replay buffer, at most 20 per room and at most two
minutes old. Restarts discard the buffer. Receiver filters, mutes and both endpoints'
blocks still apply. Whispers reach just the two endpoints. The existing moderation
ledger keeps short-lived evidence in memory. A report can submit up to 20 matching
receipts and a reason to the configured moderation service. Operators see the submitted
evidence under the [report retention policy](admin.md#report-evidence-and-retention).
Ordinary logs exclude chat bodies.

In combined mode the hub's signed profile blocks apply immediately to messages, replay,
voice, directory rows and invitation grants. ROOMS 1 adds per-connection blocks by
account id or guest session. An empty update clears only those connection preferences.
An independent region uses the blocks the client supplies. CREATE2 allow and block
keys govern admission to one hosted game. They stay private to that game.

Guest blocks in a signed profile use a server-specific contact key. It is a digest
of a fixed label, the region identity and the guest's scoped installation id.
It lets other players recognize the same guest across visits to this region.
Changing the installation or server identity changes that identifier. The guest
still has account id zero and no verified key. An identifier can block a guest,
but it cannot qualify the guest for a private allow list, trust or a role.
The installation id itself stays out of the roster.

## Game wire

The [normal framing and string encoding](protocol.md) apply. Each row below gives the
payload after the packet id and one-byte operation. A client requests `CLIENT_CHAT`
and `EXT_FILTERS`, adds `EXT_ROOMS` (128) and optionally `EXT_INVITES` (512) to HELLO's
extension word and waits for the last byte of the game offer. Bits 16 and 32 there
enable rooms and invitations respectively. Bit 64 enables TLS resume for clients
setting `CLIENT_RESUMES` (1). A missing acknowledgement disables the corresponding
new requests. Packet 26 means ADMIN only on service links. The game router assigns
that byte to ROOMS. The two routers never dispatch to one another.

| Packet | Direction and operation | Body |
|---|---|---|
| ROOMS 26 | client 0 | room index u8, zero based |
| | client 1 | count u8 up to 128, then distinct i64 blocks. Positive account or negative guest session |
| | server 0 | selected index u8, count u8, then name string and players u8 per room |
| | server 1 | one or more changed index u8 and players u8 pairs, coalesced once per second |
| | server 2 | room u8, sender session i32, name string, account i64, message i32, format u8, body |
| | server 3 | empty, failed switch |
| | client 2, server 4 | timestamp i64. The server prepends the requester session i32 on the way to the host |
| | client 3, server 5 | requester session i32 and timestamp i64. The server replaces the requester with the current host id |
| WHISPER 27 | client, **no operation byte** | destination session i32, message i32, UTF-8 text to end |
| | server 0 | unavailable destination session i32 |
| | server 1 | sender session i32, name string, account i64, destination i32, message i32, text |
| INVITE 30 | client 0 | destination session i32 |
| | client 1 or 2 | grant id i64 followed by local player count u8 on accept (1), id alone on decline (2) |
| | client 3 or 4 | friend session i32 or page cursor i32, followed by local player count u8 |
| | client 5 or 6 | [bots](protocol.md#bots): ask for a ticket, or for the bot's own place. No fields |
| | server 0 | id i64, seconds u8, sender session i32, name string, account i64, players u8, capacity u8, advert size u16 and advert |
| | server 1 | removed grant id i64 |
| | server 2 | result u8, sent 0 or unavailable 1 |
| | server 3 | more u8, count u8 up to 64, then session i32, name string, account i64, contact key string and joinable code string per row |
| | server 4 | one private LIST2 row, followed by a separate PARTY RESERVED challenge |
| | server 5 or 6 | how many bots the host's room may have u8, or a bot's ticket string |

Live room chat uses CHAT2 channel 0. ROSTER and PARTY ROLES give cards and contact keys.
Switches allow two immediate attempts and replenish one every two seconds. Whispers
share CHAT2's text checks and budget. The existing secure UDP bind and Opus path
send flat lobby audio on push-to-talk. Four simultaneous speakers share the room.
The fifth replaces the longest continuous speaker. Speech from another revision,
a blocked peer or a muted speaker cannot reach a listener.

A grant binds a random id to one inviter, recipient, game instance and policy revision.
Up to 16 pending invitations per recipient expire after 60 seconds. A sender gets three
immediate invitations and one more every 20 seconds. Accept consumes the grant once.
Only visibility and password are waived. The server checks blocks, identity, card,
capacity, game state, trust and policy again at admission. A friend lookup or a
[launcher invitation](SOCIAL_HOMES.md) gives no password waiver. The same reservation
checks cover both paths. A block or departure by the inviter before confirmation
invalidates the seat hold.

For resume, connect to the original TLS peer, send HELLO, wait for the offer, then
send PARTY RESUME with code (empty for the lobby), original session i32 and token i64.
Success returns the original HELLO id, UDP offer, fresh secure datagram keys where
eligible, and a new roster. In a game INFO and SLOTS precede the roster. No account
proof is required. The host grace defaults to 15 seconds and the seat to 120 seconds.
Invalid tokens, expired seats and blocked identities cannot reclaim a session.

## Server browser

The region requests registration capability 4096. Once echoed, HUB STATUS appends
the details below to its normal players and games fields. Clients request an extended
SERVERS WATCH by appending byte 2 after the family. ADDED and CHANGED retain their
old prefixes and append the details when known. A metadata-only change only reaches
extended watchers. A pre-login TLS STATUS request with version 2 returns packet 16,
byte 2, name string, region string, players i32, games i32 and the same details.
Version 1 remains the launcher's rules and privacy query.

Details are description string (192 UTF-8 bytes maximum), capacity i32, mode mask u8,
flags u8 and online admin count i32. Capacity is 32 rooms times 64 seats. `SERVER_MODES`
advertises Siege 1, CTF 2 and Deathmatch 4, default 7. Flags are voice support 1,
signed results active 2 and locked 4. Admins include connected owners. The public
snapshot contains no player identities or friend locations.
