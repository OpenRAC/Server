# Player keys

A player has a permanent Ed25519 recovery public key (the root) and a separate
Ed25519 public key per installation. A game never needs a private key. The
launcher signs only a fresh login request. The recovery words and optional
passphrase stay in the launcher.

## Enabling logins

Each service uses the persistent Ed25519 identity loaded from its own TLS
directory. This keeps hub and game challenges separate even in a single process.
The hub also uses its key for the directory, checkpoints and archive. Back up
these identities. Log continuity and scoped installation ids depend on them.

For a separately provisioned identity, `IDENTITY_KEY` names a PKCS#8 DER private
key. Append `.pub` to that path for the X.509 SubjectPublicKeyInfo DER public
key. The loader checks the pair. An embedder may also set
`ServerKeys.install(ServerKey)` before startup. Either override applies to the
whole process. Leave both unset to keep the separate service identities.

Login requires a completed TLS handshake on the same channel. The port and
launcher authenticate the peer using TLS 1.3 and share private endpoint pins.
The launcher verifies each signed challenge. Plain connections can play as
guests, with no key offer or password migration.

Without a server key the previous account protocol stays available. With a key,
a hub stops registering new passwords. Old clients can still use `LOGIN` over
TLS for unmigrated accounts and present their tokens to a game server. Conversion
checks the exact old name and bcrypt password, keeps the numeric id used by
stats, clears the hash, ends old sessions and invalidates existing stats grants.
V4 migrates the account. V64 stages confirmed legacy pairs for [social homes](SOCIAL_HOMES.md).
Import only confirmed numeric ids from the old service, with the smaller id in
`first_id` and the larger in `second_id`. The hub attempts the import at startup
and after migration. Both accounts must have bound a key. A removed pair stays
removed. The old account table alone has no evidence that two people were friends.

## Signing a login

The [frame and opcode tables](protocol.md#account-opcodes) use big-endian numbers.
All keys, nonces and SHA-256 digests below are 32 bytes written as 64 lower-case
hex digits. A signature is 64 bytes in hex. Sign the UTF-8 bytes up to but
excluding the colon preceding the signature. Decimal numbers use no padding.
No line terminator is signed.

1. Send `HELLO(version, name, flags | 8)` and the optional
   [relay details](protocol.md#hello-client-details). The usual `UDP` offer adds 128
   only for key clients on authenticated connections. The hub also offers 64.
2. Send `ACCOUNT BEGIN`. The service replies with `CHALLENGE` and one string.
   The role is `HUB` or `GAME`. The challenge is specific to this connection,
   expires after 60 seconds and is consumed even on a bad answer.

```text
openrac-challenge-v1:role:serverKey:randomNonce:unixSeconds:serverSignature
```

3. For a player, send `PROOF` with the following string. Split at the first
   five colons only. The certificate can contain colons. The installation id
   is HMAC-SHA256 with the ASCII 128-bit install id in hex as key and the
   server's ASCII public key in hex as message. The signed text uses the
   complete challenge, including the server signature.

```text
root:device:scopedInstall:replace:deviceSignature:certificate
openrac-login-v1:challenge:root:device:scopedInstall:replace:sha256(certificate)
```

4. A guest sends `GUEST(name, scopedInstall)` in place of a proof. A claimed
   or confusable name becomes a guest tag. A guest has no account, ladder or
   friends. The game server checks `BANNED_DEVICES` for both paths and
   `BANNED_KEYS` for signed players. Old clients supply no scoped id.
5. `LOGGED_IN(id, name, "", 0)` grants rights on this connection. An unnamed
   player has id zero and a key tag. Game member lists add a four-digit tag to
   claimed names. The game signs in separately on each server. There is no
   reusable login token. `SESSION_INVALID` refuses a proof. `ALREADY_PLAYING` (16)
   requires a fresh challenge and explicit signed consent (`replace=1`).
   Otherwise send `replace=0`.

The certificate is a `start` record followed by any root-signed `recover` and
device-signed `link` approvals needed to reach this device, joined by `~`.
The path is limited to 7168 bytes and the proof to 8192. A server without a
local profile can verify this path for tag-only play. A known profile always
takes precedence, including revocations and deletion. An isolated server cannot
know about revocations it has never received.

## Launcher requests

After the hub's feature offer, send `IDENTITY(request, oldPassword)`. Only
migration supplies the second string. The response is `REPLY(text)`. The
launcher uses one short connection per request.

| Request | Result |
| --- | --- |
| `check:nameHex[:root]` | `free`, `taken`, `close` or `invalid`. The optional root identifies a returning owner. |
| `status:root` | Current public state, `missing` or `deleted`. |
| `pair:device:unixSeconds:signature` | A five-minute code. The device signs `openrac-pair-v1:device:unixSeconds`. |
| `find:code` | The device key matching the first 12 hex digits of SHA-256 of `openrac-pair-v1:device`. |
| `owner:device` | The approving account root, or empty until approved. |
| `certificate:device` | Public delegation path. |
| `apply:record` | New public state or a short refusal code. |

```text
ok:version:nameHex:commaSeparatedDevices:lastRecovery:pendingUntil:blockedUntil
openrac-id-v1:root:version:action:author:value:work:authorSignature
```

Version 1 is `start`, signed by the root for its first device. Each next record
increments the version by one. `start`, `claim` and `migrate` require the first
24 bits of the SHA-256 of the signed text to be zero. Other actions use zero
for work. Claims and migration encode the name as hex. Names use 1 to 16
printable ASCII characters with no edge spaces. ICU UTS 39 skeletons include
the narrow glyphs in the game font. Service and guest labels are reserved.
Unmigrated names stay reserved. Existing legacy collisions need operator review.

A linked device can `link` another device with a current code, `revoke` another
device, `claim` a name, `delete` the account or `cancel` a pending recovery.
The device limit is 16. The old name stays reserved for 30 days on a rename
or deletion. The owner may undo a rename once during its 30-day interval.
An administrator in `NAMES_ADMINS` can sign `remove` with a public hex-encoded
reason of 1 to 128 printable characters. This forces a rename and preserves
the account. Reserve old moderator keys for historical verification.

The root can immediately `recover` onto a new device, replacing all other
devices, or veto a weaker recovery. The launcher polls public state while
unlocked and reports recovery or removal. `RecoveryWait` defines one 72-hour
wait and a seven-day cooldown after a veto. The home validates the restricted backup
signature or three eligible trustee approvals before it journals a wait.
The candidate signs again to finish it.

## Replicas and archives

Use PostgreSQL for a persistent hub. The memory store is temporary. Each
committed public change adds one line, ordered and countersigned by the hub.

```text
openrac-log-v1:sequence:previousHash:unixSeconds:accountId:record:hubSignature
```

Sequence starts at 1, with an all-zero predecessor. Hash the entire previous
line without its newline. The log contains public identifiers, names and
signed moderation reasons. Deleting an account retains this public history.

Set `NAMES_HUB_KEY` on every listed region. Set the same comma-separated
`NAMES_ADMINS` as the hub. Regions fetch pages of up to 30 entries on
registration, on change notifications and every ten minutes. They verify the
chain, signatures, authorizations and name rules locally. `NAMES_INDEX` points
to a sorted MVStore with a 4 MiB cache. Keep this file across restarts.
For faster bootstrap, set `NAMES_SNAPSHOT` to the latest verified monthly
checkpoint file before first start. The region checks the pinned signature,
each current claim and the device approvals, then asks for later entries.
Full replay is available by starting with an empty index and no checkpoint.

The hub exports UTC monthly files under `NAMES_EXPORT` hourly, with one
signed checkpoint per month. Checkpoints include the latest owner claim,
device approvals, live holds and revision floors for deleted accounts.
To rebuild an empty hub, combine all monthly files from both repositories
in a local directory, provision the original hub key and admin pins, and
set `NAMES_IMPORT` to that directory for startup. The entire archive is
verified before importing. Remove the setting after restoring. Password
accounts and match history still require database backups.

### Hourly publication

Publication is off by default. The hub holds no git credentials. Configure
Crow's `names-hourly` cron on the protected default branch at `0 * * * *`.
Mount the export read-only as in [the workflow](../.crow/names.yaml).

| Bot environment | Crow secret or source |
| --- | --- |
| `NAMES_GIT_TARGET` | `names_git_target`, the Forgejo OpenRAC/names URL with a bot credential scoped to that repository |
| `NAMES_ARCHIVE_TARGET` | `names_archive_target`, optional separate URL and write credential for closed months |
| `NAMES_HUB_KEY` | `names_hub_key`, pinned separately from the export |
| `NAMES_ADMINS` | `names_admins`, historical moderator public keys |
| `NAMES_EXPORT` | Read-only local export mount |

The job verifies the staged records and checkpoints, checks previously
published prefixes, publishes the archive first and skips empty commits.
Without an archive target it keeps all months in the main repository.
Configure the GitHub mirror in Forgejo. Keep credentials out of the hub,
the export directory and tracked configuration.
