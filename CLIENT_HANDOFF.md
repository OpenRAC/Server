# RAC3 client handoff

The fixed PAL and NTSC-U clients need no update for ordinary matches,
integrity retirement, signed results or host removal. This file describes
the remaining controls and optional display extension. The complete
[packet reference](docs/protocol.md) includes the score and relay layouts.

## Link setup

Each TLS frame starts with a big-endian u32 byte count excluding itself.
The counted body starts with a u8 packet id and, where applicable, a u8
opcode. Integers below are big-endian unless explicitly marked. A string
is an i16 UTF-8 byte count and that many bytes, with -1 for empty.

Both HELLOs (0) use version string, name string, flags u8, relay
protocol u16, build string, disc u8, width u8, mod declaration string
and extensions u32. Use flags 254 and mask 48 for discovery, flags 255
and mask 32767 (0x7fff) for the [game link](docs/protocol.md#rac3-packet-and-capability-table).
EXT_RESULTS is 16, EXT_FILTERS 32 and EXT_FAIRPLAY 1024. RESULTS is packet 25 with START 0, CHECKPOINT 1, FINAL 2,
SIGNED_RESULT 3, ACK 4 and INDEX 5. INDEX has one schema byte, 1.
Packet 26 carries ADMIN on service links and ROOMS on game links. Upgrade all three
services together when moving from the previous integrated server.

On the game link read the UDP offer (6) as UDP credential i64, port i32,
features u8, resume credential i64, policy string when CLIENT_POLICY is
set and final offer u8 when CLIENT_CHAT is set. With EXT_ADMIN and EXT_VOICE_MUTE,
handle [GAME_ADMIN 11](docs/protocol.md#commands-and-reports) before that offer.
Use TLS and confirm FILTERS
before submitting private policies. Fail closed on unsupported servers.

## Trusted rooms

The current reader accepts MP_TRUSTED. The creator in mp_filters.c sends
voice and hidden only. Add a trusted-only choice, include it in the
no-fallback check, and show it in the room browser. No score or claim of
trust goes on the client wire. The region checks the authenticated account
against fresh hub scores at creation, reservation and admission. Configure
an official managed region with ADMIN_ACTIONS enabled and TRUSTED_MIN_SCORE
from 1 through 100. A missing score cannot grant admission.

The following are PARTY (1) bodies after the opcode. A game header is
schema u8 1, family string rac3-60-1 and local players u8 (1 or 2).
Each key list has count u8 (0 to 64) and that many distinct lowercase
64-hex public key strings. Password fields hold at most 32 bytes.

| Opcode | Body in wire order |
|---|---|
| 17 CREATE2 | game header, capacity u8, title string (64 bytes maximum), flags u8, platforms u8, inputs u8, blocked keys, allowed keys, password string |
| 18 JOIN2 | game header, route u8, code string, listing revision i32, password string |
| 19 LIST2 request | game header |
| 19 LIST2 reply | schema u8 1, count u8 (up to 32), then the following row per game |
| 20 CHANNEL2 | schema u8 1, channel password string. Reply is u8 0 or ERROR ordinal plus one |
| 21 RESERVED | server sends eight opaque bytes. Confirm within 20 seconds with schema u8 1 and those same eight bytes |

A row is code string, host name string, occupied u8, capacity u8, title
string, advert length u16, advert bytes (up to 512), revision i32, flags
u8, phase u8, reserved seats u8, platforms u8, inputs u8, host RTT i16,
estimated RTT i16 and host public key string (empty for guest). A missing
RTT is -1. Phase is STAGING 0 or STARTED 1. Allowed nonzero platform and
input masks use CARD bit positions with maxima 31 and 63. CREATE2 flags
are VOICE 4, HIDDEN 8 and TRUSTED 16. LIST2 also has LOCKED 1, FULL 2
and a negotiated [Quick Match preference](docs/protocol.md#quick-match-preference).
On POLICY_CHANGED (20) refresh the row. FILTERED (21) denies the selection.
The client already has a CHANNEL2 prompt. Confirm a reviewed locked
destination can reach that prompt from launcher discovery without bypassing
the existing TLS and policy checks.

## Signed invitations

The current invited(code) already checks the launcher inbox and selects
route 2. When opening an inbox item, select its exact endpoint before
matching the room code. Only preselect a room for an unexpired invitation
that includes a code. An endpoint alone opens the lobby.

The hub request is ACCOUNT (13), IDENTITY (8), a string containing
`home:openrac-social-v1|root|device|join|next|peer,expires,location|signature`
and an empty string. The device signs the UTF-8 bytes from openrac-social-v1
through location, without the home prefix or final separator. Public keys
and signature are lowercase hex. The next social revision and expiry in
epoch seconds are decimal. Expiry must be within 600 seconds. Location is
lowercase hex of at most 256 ASCII bytes containing host:port, optionally
one space and a six-character code from ABCDEFGHJKLMNPQRSTUVWXYZ23456789.
Bracket IPv6 literals. An invitation requires an accepted friendship.

Send JOIN2 with route 2, just the code, the selected revision or zero
without a fresh row, and the separately entered room password or empty.
Direct entry uses route 0. FIND uses route 1, empty code, zero revision
and empty password. No signature, endpoint, social list or additional
field follows JOIN2. The region applies the same checks on both code routes.

## Host removal

Use the current target's session id. PARTY KICK (11) carries just that
i32. The negotiated alternative is PARTY ACTION (22), operation u8 0,
target i32, duration i32 in seconds (1 to 604800, current client sends 3600
for a kick), nonblank reason
string (1 to 128 bytes). PARTY RECEIPT (23) returns operation u8 and
accepted u8. Only REPORT (operation 6) appends an evidence count u8
(up to 20) and pairs of id i64 and 32 raw digest bytes. PARTY EVIDENCE
(24) is sender i32, CHAT2 message i32, id i64 and the digest. PARTY ROLES
(25) has count u8 then session i32, operation mask u16 and public key
string per member. Bit zero permits KICK. Refresh after host changes.
Operations 0 through 8 are KICK, MUTE_CHAT, MUTE_VOICE, BAN_KEY, BAN_DEVICE,
BAN_PREFIX, REPORT, GRANT and REVOKE. BLOCK and ALLOW stay client-local.

Keep the host's existing action available for a retained away member.
PARTY RESUME (10) broadcasts session i32 and returned u8, zero for away.
For idle classification the server can request summaries with INTEGRITY
(15) OBSERVE (4), generation u32 then request u8 1. ACTIVITY (6) carries
generation u32, own settings slot u8 and any activity u8 (0 or 1).
Continue reporting per local seat. No new idle assertion is accepted.
The host chooses removal. Silence cannot trigger a kick.

## Game Over

Keep the reliable host broadcast on class 2 channel 5. Its 0x68-byte
little-endian body has reason 1 through 5 at offset 0 and command 0x82
at 0x0c. Send the wide companion first when required. Send RESULTS FINAL
after the broadcast using the [observation layout](docs/protocol.md#signed-rac3-results).
On leaving map overlays 40 through 55 the host already sends PARTY STATE
(15) with STAGING u8 0 and flags u8 0. These signals retire the vote.
PARTY LOADING (16) with i16 zero can also mean hero attachment. Keep it
separate. Update the native protocol notes on missed replies. A missing
vote, including a silent host, supplies no evidence of a mismatch.

## Optional structured notices

Existing clients receive UI (10), NOTICE (3), text string only, split
at UTF-8 boundaries into at most 256 bytes per frame. To display the
additional fields, request EXT_NOTICES 64 on the game link with CLIENT_CHAT
and check OFFER_NOTICES 8. Keep
discovery at 48. For a negotiated broadcast read text string (up to
256 Unicode scalars, 1024 UTF-8 bytes), kind u8 (INFO 0, WARNING 1,
MAINTENANCE 2), action string (empty or `server:[a-z0-9_]{1,24}`).
A text-only NOTICE remains legal when no bytes follow the text.
Never invoke an action on receipt. On explicit player selection send
UI ACTION (2) with the key string without the server prefix and i32 0.
A normal UI GET (0) sends family string. DESCRIPTION (1) returns
revision i32 and up to 32768 public JSON bytes through the frame end.

## Recovery readers

A primary can veto a pending recovery. Journal consumers should verify
`openrac-id-v1:root:next:cancel:hubKey::0:signature` against the authorized
ordering hub. The candidate field is empty. The signed bytes end at the
zero before the final separator. Keep the existing device and paper
cancellation rules. A veto blocks a new request for seven days.
