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
| `web:code` | [Website sign-in](#website-sign-in) challenge |
| `web:code:root:device:signature` | One approval, returns `ok` |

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

## Website sign-in

The website starts `POST /v1/web/login/launcher`. Its server keeps `id` and
`pollToken` private and shows `code` and `link`. The code has eight uppercase
Base32 characters (A through Z and 2 through 7, no padding). The link format is
`openrac://login?code=<code>&origin=<percent-encoded-origin>`. A manually
entered code uses the same exchange. The link never selects a new hub.

1. Use the configured hub over authenticated TLS with CLIENT_KEYS. After the
   feature offer, send `IDENTITY("web:<code>", "")`. The hub's REPLY contains
   the exact first line below. The nonce is 32 random bytes in lowercase hex.
   The deadline is a decimal Unix second, 120 seconds from issue.
2. Check the pinned hub public key, code and deadline. Decode `originHex` as
   lowercase hex of the exact UTF-8 website origin. Check the trusted site
   origin and the link's decoded origin if present. Show the account, origin
   and code together. Show “Same network” for `near` or “Different network”
   for `far`. Default to No and require explicit confirmation. Reject unknown
   fields, missing fields and mismatches. A network match does not prove
   who opened the browser.
3. Append a colon, the account root, a colon and the active device public key
   to that reply. Sign the UTF-8 bytes of the second line with the device's
   Ed25519 key. No spaces, quotes, length prefix, NUL or newline are signed.
   Send the third line as the first IDENTITY string and leave the second
   empty. The response is `ok`. A stale or consumed code returns `expired`
   and a wrong key or signature returns `owner`.

```text
openrac-web-v1:hubKey:code:originHex:nonce:distance:until
openrac-web-v1:hubKey:code:originHex:nonce:distance:until:root:device
web:code:root:device:signature
```

The literal `distance` field is `near` for the same IPv4 /24 or IPv6 /64
and `far` otherwise. The hub compares the launcher socket peer with a
keyed digest of the browser network. It repeats the comparison for the
signature. A changed result needs a new confirmation. Never infer this
field from the link or send an address from the launcher.

The site polls `GET /v1/web/login/launcher/{id}` with the original Origin
and the polling token as bearer. The hub binds the approval to a digest of
origin, id and token. It replies pending until approved and rechecks device
membership at redemption. Only the first successful poll gets a website
session. Invalid, consumed or timed-out polls return expired. The hub
retains up to 4,096 requests. A full table drops the one due to expire
first. An evicted poll also returns expired.

## Binding a website account

Use an unclaimed root and a linked device. Create the normal root-signed
`start` record first for a new installation. Read the current version from
`status:root`. Sign the following string through `work` with the device key.
Use the next version, the exact registered name as lowercase ASCII hex and
the usual 24-bit proof of work. Send this request with the website password
as the second IDENTITY string over authenticated TLS to the hub.

```text
apply:openrac-id-v1:root:version:migrate:device:nameHex:work:deviceSignature
```

Discard the password immediately. The normal public state reply confirms
binding. The website password stays valid for the site. An already claimed
root or a bound name cannot be used for this step. A legacy migration still
clears its game password. The launcher can follow
`openrac://rename?name=<percent-encoded-name>` with a confirmed signed
`claim` and `openrac://delete?account=<id>` with a confirmed signed
`delete`. Check the active account first. Never sign just because a link opened.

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
An official region fails startup before registration without a valid pin and a
readable, writable index. A combined official hub uses its own directory and
must pin its own key. An empty index requests a fresh signed checkpoint over
the registered TLS connection, then follows the tail. The region checks the
pinned signature, sequence, current claims and device approvals before commit.
A lost transfer retries on reconnect or the next poll. Older hubs use full
replay. A local `NAMES_SNAPSHOT` can still seed the index offline.

The hub exports UTC monthly files under `NAMES_EXPORT` hourly, with one
signed checkpoint per month. Checkpoints include the latest owner claim,
device approvals, live holds and revision floors for deleted accounts.
To rebuild an empty hub, combine all monthly files from both copies
in a local directory, provision the original hub key and admin pins, and
set `NAMES_IMPORT` to that directory for startup. The entire archive is
verified before importing. Remove the setting after restoring. Password
accounts and match history still require database backups.

### Hourly publication

Publication is off by default. The hub holds no git credentials. Configure
Crow's `names-hourly` cron on the protected default branch at `0 * * * *`.
Serve the export read-only over HTTPS at `NAMES_EXPORT_URL`, as in
[the workflow](../.crow/names.yaml). Allow only GET, no folder listing, only
`index.txt` and `YYYY-MM.log|snapshot`, and turn caching off
(`Cache-Control: no-store`, plus a Cloudflare bypass rule for the path).
The hub writes `index.txt` last: one `sha256 size name` line per file.

| Bot environment | Crow secret or source |
| --- | --- |
| `NAMES_GIT_TARGET` | `names_git_target`, the Forgejo OpenRAC/Server URL with the bot's write token |
| `NAMES_GIT_BRANCH` | `player-directory` in the workflow; empty means the default branch |
| `NAMES_ARCHIVE_TARGET` | `names_archive_target`, optional URL for closed months, often the same as above |
| `NAMES_ARCHIVE_BRANCH` | `player-directory-archive` in the workflow |
| `NAMES_HUB_KEY` | `names_hub_key`, pinned separately from the export |
| `NAMES_ADMINS` | `names_admins`, historical moderator public keys |
| `NAMES_EXPORT_URL` | Public HTTPS address of the export |
| `NAMES_EXPORT` | Local export folder, used only without `NAMES_EXPORT_URL` |

The job downloads only files whose hash changed, retries a torn copy three
times, verifies the staged records and checkpoints, checks previously
published prefixes, publishes the archive first and skips empty commits.
Without an archive target it keeps all months in the main repository.
Protect the default branch so the bot can push only to its own branches.
Configure the GitHub mirror in Forgejo. Keep credentials out of the hub,
the export directory and tracked configuration.

## Require a new name

Build `:api:buildApiJar` and run the command from the API service account
with its normal TLS identity, hub address and pin. The hub must authorize
the API identity in `ADMIN_KEYS` or run in combined mode.

```sh
scripts/remove-name.sh 42 "Current name" "Breaks the name rules"
```

The reason is public, 1 to 128 printable ASCII characters. The hub checks
the exact current spelling before signing and ordering a removal. A stale
selection changes nothing. Older log readers should include the hub public
key in `NAMES_ADMINS` before use. The removed spelling is held for 30 days.
Refresh the launcher account to choose another name immediately. Stats,
devices and account number stay with the key.
