# Deadlocked

Ratchet: Deadlocked plays online the way Up Your Arsenal does: the same logins, parties, relay,
chat, voice, friends, clans and signed results. This file has what is different. Its PAL and NTSC-U
discs share the family `rac4-60-1`, and its games call themselves `rac4-online-1`.

## What the games share and what they keep apart

| Both games together | Each game by itself |
|---|---|
| accounts, player keys, names and staff | parties, the party list, Quick Match and reservations |
| friends, blocks, clans and their inboxes | lobby rooms and their chat (`LOBBY_ROOMS`, `DEADLOCKED_LOBBY_ROOMS`) |
| sanctions, reports and trust | invitations inside the game, and the players it lists |
| relay limits, movement over UDP, voice, resuming | menus (`rac3.json`, `rac4.json`) |
| the store of signed results | the verified ladder, the website's boards and totals |

The server knows a client's game by the version in its HELLO, up to the first dash. A version that
names neither game counts as Up Your Arsenal's, as before.

[Custom maps](custom-maps.md) are offered to Up Your Arsenal alone: a map file names the disc's map
it stands on by that game's numbers.

## Maps and modes

| Map | Name | Map | Name |
|---:|---|---:|---|
| 41 | Battledome Tower | 48 | Mining Facility |
| 42 | Catacrom Graveyard | 50 | Torval Ruins |
| 44 | Sarathos Swamp | 51 | Tempus Station |
| 45 | Dark Cathedral | 53 | Maraxus Prison |
| 46 | Temple of Shaar | 54 | Ghost Station |
| 47 | Valix Lighthouse | | |

The split-screen program of a map is its number plus 20. The modes are Conquest 0, Capture the Flag
1, Deathmatch 2, King of the Hill 3 and Juggernaut 4. The first two always have teams, Juggernaut
never has, and the other two have them when the host's rules say so.

## Players of a room

The server refuses a client that names one game a room of the other with `OTHER_GAME`: opening,
joining, finding and listing one, and taking a seat back. Clients that name none count as Up Your
Arsenal's, and the families of its old builds are its own too.

A party holds up to 24 (`FAMILY_PARTY_SIZES`). A game says in its HELLO how many it can hold and is
refused by wider rooms, so builds that hold the disc's ten play among themselves.

The game's own tables have ten rows. In a room of more than ten the host sends the others ahead of
them: relay kind 4 for the settings and kind 5 for the match's scores, each half right before its
own. A room of ten or fewer uses neither.

## Relay payloads

The kinds and envelopes are [Up Your Arsenal's](protocol.md#relay-payloads), but for kinds 6 and 7,
which Deadlocked does not use. Sizes below exclude the class and the channel. Offsets are the
game's, from its first byte. Everything in a message is little-endian.

| Channel | Bytes | Checks |
|---|---|---|
| 0, 10 | 28, 32 | the sender holds the slot in byte 0 |
| 1 | 28 | every id names a player of the room; a mine's (kind 14) also its owner; any other kind is 6 or more without its top bit |
| 2 | 3 | |
| 3 | 24, or 18 with bit 2 of byte 0 | a vehicle's id |
| 4 | 24 | weapon, text and line exist, and the sender holds the victim in byte 2 |
| 5 | 1256 | host only |
| 9 | 24 + 8 + packed pad, 17 more with the extension | the sender holds the local player |
| 11 | 8 | |
| 12 | 12 + the count in bits 4 to 9 of its first word | the object's creator can be in the room |
| 13 | 52 | shooter and target are two players who hold their slots; sent to the target's console only. The weapon (byte 4) is 1 to 3, byte 5 has two bits, the word at 14 only bits of `0x0081FDE1`, the damage (float at 18) is above 0 and below 10,000, each of the four push floats at 26 is below 10,000 either way, and the place at 42 lies in 0 to 1,024 |
| 14, 15 | 40, 16 | the sender holds the shooter; the pushed player is in the room |
| 16, 17 | 1 | a player or 255; 17 is the host's. The game reads the low four bits, so only rooms of more than 16 check the whole byte |
| 19 | 88 | to the host only, for as many players as the sender registered |
| 20 | 32 | slot and state in range; a member speaks for its own slot, the host for all |
| 21 | 248 | host only, answers 1 to 7 |
| 22 | 4 | 0 or 1 |
| 23 | 88 | host only, the rules of the match |
| other | | refused |

Channels 0 to 18 are refused until the settings name a map, except 5.

Net objects are kind 2 with four 32-bit words (id, type, owner, creator) and the record: 192 bytes
for a player, with the slot at +0x54, and 452 for the settings. An id's high half is its creator's
client number plus one. A new host takes the settings over with their old id and creator.

Kind 4 is 564 bytes, the settings' id and 14 rows, a column at a time:

| Offset | Bytes for each row | Column |
|---:|---:|---|
| 0 | 4 in all | the settings' id |
| 4 | 16 | name |
| 228 | 8 | clan |
| 340, 354, 368, 382 | 1 each | skin, team, client, state |
| 396 | 8 | the two rank floats |
| 508 | 4 | account id, which the server passes on as it is |

A seat's team is below the room's width. When everybody plays alone, each player has a team of his own
with the number of a slot, past nine too. In a match of teams such a number counts as no team. Kind 5 is the room's width,
then every score table of channel 5 for the players past the tenth.

Whoever comes back to a room gets [what it missed](protocol.md#relay-payloads) but for channels 0, 3,
9, 13, 14, 15 and 22, which are of no use later. Channel 19 is a request to join here and is kept.

Rooms are listed with an advert of 126 bytes that holds the rules at +38. The rules on channel 23
replace the advert's from then on.

## Game data check

Challenges, votes and their end are [the same](protocol.md#game-data-check). After the first ten
challenge bytes the digests have:

* Shared: the settings' level (2 bytes, the map's own number also with a split screen) and mode (1),
  the rules (0x58), the 20 item records without bytes 40..41 and A0..A3 (hex), then the records of the
  alpha, omega and special mods (0x1F8, 0x1F8 and 0x118 bytes).
* Disc: the region byte (1 PAL, 2 NTSC-U), then bytes A0..A3 of each item record, an address in the game.

Bytes 40..41 say who has taken the item. They are no rule: a build that digests them is found
different as soon as one player changes his weapon, which ends a match of two.

## Results

START, CHECKPOINT and FINAL are the [same packets](protocol.md#signed-rac3-results) with another
observation. Its numbers are big-endian like the rest of the packet:

| Field | Type |
|---|---|
| width | u8, as START gave it: at least 10 |
| reason | u8, 0 in a checkpoint |
| winner | i32: the broadcast's winning team (+0x2C), or its winning player (+0x30) when everybody plays alone; −1 in a checkpoint |
| team scores | ten u16 |
| for each slot | kills, deaths and suicides u16, captures and saves u8, objective u16 |

The objective is Conquest's points, or the whole seconds on the hill or as the Juggernaut. The
fraction is cut off, and nobody has more of them than the match had. The server compares the report
with the host's own broadcast on channel 5 whose event byte (+0x0C) is 0x82:

* Every row of a player who is still there has to be the same. Counts below zero read as 0. The game
  leaves old numbers in free slots, which a report has as 0.
* The team scores have to be the same where the broadcast has them, in Conquest.
* Everywhere else a team's score is the sum of its players' captures, seconds or kills without
  suicides. Whoever left counts on for the team, up to 21 above his last row. A team without players
  has 0, and so has every team when everybody plays alone.
* The winner is worked out from the scores when the time was up. A broadcast that names another one
  is refused with the report.

| Reason | The match ended because |
|---:|---|
| 1, 10 | the time was up; the higher score wins and a tie has no winner. With the survivor or the nodes rule there is none either: the report has neither who lives nor who holds which nodes |
| 2 | somebody reached the frag limit |
| 4, 6 | a team reached Conquest's points, or its nodes |
| 5 | a team reached the capture limit |
| 7 | somebody held the hill long enough |
| 8 | one side was left alive |
| 9 | one side was left in the match |

A signed Deadlocked match has schema 2. It is [schema 1](protocol.md#signed_result-schema-1) with
the family `rac4-60-1`, ten team scores of u16 instead of two, and rows of 10 bytes as above. Schema
1 is unchanged, byte for byte. The hub still announces schema 1, which older servers compare
exactly.

A game gets the results of its own kind only, as it cannot read the other's. The rest wait until the
player starts the other game or the hub has taken them.

Update the hub before the game servers and the launchers. An older one also refuses the friends'
status and the game invitations of Deadlocked, which name their game. It cannot read schema 2, and
Deadlocked's matches wait on their game servers until it can.

## Ladders

The hub keeps one [verified ladder](stats.md#ranking-policy) per game under the same policy. A
client's STATS requests name their family and get that game's ladder. The website reads Deadlocked's
boards with `?game=rac4`: `overall`, `ctf`, `deathmatch`, `conquest`, `king_of_the_hill`,
`juggernaut` and `clans`. Without `game` it means Up Your Arsenal, as before.

## Campaign together

Two to four players play the disc's campaign in rooms of the family `rac4-coop-1`. Every game runs
the same level from the same input, so the server only passes messages on. It does not read them,
rate the match, check the game data or keep a result.

A game asks for EXT_CAMPAIGN (0x100000) in HELLO, next to EXT_RELAY_STATE and EXT_FILTERS. The server
grants it in the bits of SECURE_UDP (packet 20). Without that grant the server has no such rooms,
and a request that names their family closes the connection.

### Rooms

The rooms use the [versioned requests](protocol.md#room-policy-and-moderation) (CREATE2, JOIN2, LIST2
and RESERVED), chat, voice, invitations, kicks and resuming as every other room. What is different:

* CREATE2, JOIN2 and LIST2 name `rac4-coop-1` and one player. A room has 2 to 4 places: a larger
  size is cut to 4, and a smaller one closes the connection. The older requests are answered with
  `OTHER_GAME`.
* Everybody plays the host's disc and build. The server compares the region byte and the build string
  of HELLO, which has to be the same text on every platform, and says what differs: `INCOMPATIBLE`
  with `disc`, `build` or `protocol`, and denial 8, 9 or 6 in the list. Mods need no check, as the
  server takes no game with any.
* Friends only is CREATE2's list of allowed keys, and a room with a code its hidden flag.
* A seat can be taken at any time while one is free, also after STATE says that the match started. A
  leaver's seat is free at once.
* When the host leaves, or stays away for `HOST_GRACE_SECONDS`, the first of its successors or else the
  lowest slot hosts, and the campaign goes on. Whoever loses the connection keeps the seat for 120
  seconds.
* Everybody hears everybody all the time.

The host lists the room with an ADVERT of five bytes. While it is broken nobody gets in.

| Offset | Type | Field |
|---:|---|---|
| 0 | u8 | version, 1 |
| 1 | u8 | level, 21 to 35 |
| 2 | u8 | difficulty, 0 to 4 |
| 3 | u16 | mission, as the game numbers it. The server passes it on |

Whoever follows an invitation or comes back learns from the last byte of
[SLOTS](protocol.md#party-opcodes) that the room plays the campaign.

Places, players and whether the campaign started are in the row that the server writes.

### Messages

All messages are RELAY frames (packet 7) with the target i32, then relay kind 1, class 2, the channel
and the message. What does not fit the table is dropped.

| Channel | Bytes | To | Each player may send |
|---|---|---|---|
| 40 input | 16 to 420 | everybody | 90 a second, 120 at once |
| 41 control | 4 to 1,024 | one or everybody | 30 a second, 60 at once |
| 42 state | 4 to 4,096 | one | 256 KiB a second, 512 KiB at once |

Past a rate the message is dropped, never the player. The relay's [flood limits](limits.md#relayed-frames)
count these too.

**Input** also goes over UDP: datagram kind 4 carries the message alone, without target and header,
and arrives with the sender's session in front. The server sends it on at once, over UDP to everybody
whose [path](protocol.md#rac3-movement-over-secure-udp) works and over TCP to the others. It keeps
and repeats nothing: a message has to repeat what its readers have not answered. When the last
confirmed probe is a while ago a reader gets both, so games have to ignore what they already had.

**After a drop** the server sends control messages again. Input and state are not kept, so a game
that comes back asks for a copy of the state.
