# In-game moderation

## Set up a region

Run the normal game server with TLS and verified player keys. Copy the operator's **public player root** (64 lowercase hex digits) to `SERVER_OWNER_KEY` in the server's `.env`. Keep the private key in the launcher. The verified player gets the owner badge, can grant and revoke local admin, and has all server actions. Leaving this setting empty gives nobody a local owner grant. Existing scoped hub grants also apply.

Give each region a separate private `MODERATION_DIR` (default `data/moderation`). The process needs permission to create and atomically replace files there. Back up `policy.json` and the owner's append-only `actions.jsonl` together. The first holds local grants, restrictions and trust history. It also holds pending cases on an independent region. The second records who acted, when, the target, reason, duration and operation. Treat both as sensitive. The runtime stores address subjects as digests. Keep the directory outside web roots. An unreadable policy stops startup.

Set `APPEAL_URL` to an optional HTTPS page. A live decision and a refused login show the action, author, reason, remaining time and appeal domain. Links are plain text. A local rename decision refuses the old name until the player changes it in the launcher or the decision expires. Official removal from the public name directory uses a separate signed instruction below.

## Authority and admission

The server recalculates permissions for the issuing session and the selected member of the same game or lobby room. A host can change sides during staging and remove a lower-ranked member. The creator can also mute chat and voice independently. **Creator mutes end with the game**, including when the creator also holds server rights. They survive a return to that game and host migration.

[Website appointments](admin.md#first-owner-and-roles) apply while the player is online. Moderators can kick a lower rank, mute chat or voice, ban a key or installation for up to a week and read reports. They cannot decide reports, delegate, ban networks, require a rename or move teams. New clients can [negotiate the moderator badge](protocol.md#game-administration). Older clients see an ordinary player badge and still receive their allowed actions.

Server admins can kick from the server, issue key and device restrictions, require a rename, send a broadcast, close a game, review reports and edit or lift local restrictions. The owner can also ban an IPv4 address, an IPv4 /24 or an IPv6 /64. Shared addresses can include unrelated households, mobile users and the operator. Check the warning before applying a network ban. A kick removes the player immediately. Choose a ban to refuse a later login. A managed hub decision remains under that hub's control. Signed subscriptions change only by a new release or expiry.

Server and game passwords share a rolling ten-minute failure history. The
fifth failure for a player or twentieth for an address starts a full
ten-minute lockout when verification finishes. It applies across reconnects.
Pending checks reserve slots. Successful checks release their slots, and
refused attempts do not extend the lockout.

The server checks the private allow and block sets before revealing admission details. It rechecks capacity, trust, device masks, password authorization and both fresh latency samples when the player takes a reserved seat. Highest ping is the sum of the two server-measured round trips. Missing or stale measurements prompt a retry. The region allows one open game per creator and `MAX_GAMES_PER_IP` per address (default four). All-away games expire at 120 seconds. A verified key shares a 750 ms interval across join paths.

`MIN_CLIENT_PROTOCOL` and `MAX_CLIENT_PROTOCOL` bound the accepted relay version inclusively. The defaults 0 and 65535 retain legacy compatibility. Players in a game still need matching protocols. A new key is limited to quick chat until it completes `QUICK_CHAT_MATCHES` games here (default three). The first refused line of a session brings a notice with the games finished and needed. A qualifying game has at least two participants, a recognized map, at least 30 seconds of play and the player present at both ends.

## Voice restrictions

A secure game client offering EXT_ADMIN and EXT_VOICE_MUTE (0x2000) receives GAME_ADMIN
(packet 28), command 11 after HELLO, on resume and when restrictions change. Its signed
32-bit value gives the remaining seconds. Zero lifts the mute and -1 keeps it in force
until a later update. A game-only mute can outlast a shorter account restriction.
The server still checks voice admission on every frame. Older clients keep the sanction
notice and the voice channel's rejection.

## Review evidence

In combined mode both game menus and the website's staff pages use the [same review queue](admin.md#report-evidence-and-retention). The API stores cases in PostgreSQL when configured and in memory otherwise. Independent regions keep local game cases in `MODERATION_DIR` until review. Accept or dismiss each case after checking the subject, reporter, time, note, admitted chat lines and any player states. One game and target share one report group for 24 hours. The lobby uses the reporter and target pair. A reviewer cannot decide a case involving themselves. A decision updates reporter accuracy and local trust. No number of reports issues a ban.

A modern recipient returns up to 20 displayed chat lines with server receipts. The server verifies those bytes against short-lived recipient records. For play it retains the first admitted movement digest per second. An observer submits one compact simulation sample per remote seat each second. Its digest is paired with recent forwarded movement for the same generation. A manual report can attach up to 60 seconds. The server discards unmatched samples. Reviewers see sender ids, the observer, subject, generation, slot and times of server movement. These observations describe the reporter's simulation. The server does not independently simulate health or physics.

The in-game Tab page requests one case with GAME_ADMIN command 10. It displays the verified
chat, movement times recorded by the server and up to 60 player observations from the last
minute. The observation flags help an admin interpret each sample.

Receipts and movement hashes expire from RAM within two minutes on the monotonic clock.
The report retains wall-clock timestamps for the audit log. Quick reports use the same ledger to resolve displayed message ids and digests. Only evidence selected for a case enters the case file. Voice audio is never included. Automatic relay complaints identify the reporter and channel separately from the server's own refusal counters. A second fair-play vote requires a different identity, an overlapping reason and recent server-observed movement. It supports review only.

## Publish a signed list

Build the server jar with `./gradlew --max-workers=4 :server:buildServerJar`. The following commands use its bundled dependencies. On a POSIX machine, use a fresh private directory outside the repository for the issuer key.

```sh
jar=services/server/build/libs/openrac-server-1.0.0.jar
publisher=com.openrac.server.tools.BanListPublisher
java -cp "$jar" "$publisher" key "$HOME/club-issuer"
java -cp "$jar" "$publisher" sign "$HOME/club-issuer" draft.json release.json
```

The first command prints the public pin. Save it separately. Keep `issuer.pk8` private. The signing command checks the draft and verifies the release before writing a new file. For example, replace the example player root and Unix times with the current decision.

```json
{
  "issuer": "club",
  "serial": 1,
  "issuedAt": 1800000000,
  "expiresAt": 1800604800,
  "entries": [
    {
      "account": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
      "action": "BAN",
      "reason": "Harassment",
      "startsAt": 1800000000,
      "duration": 86400,
      "appeal": "https://club.example/appeal",
      "revoked": false
    }
  ]
}
```

Commit only the signed release in the public list repository. Serve its exact bytes at a stable raw HTTPS URL. A formatter or appended newline invalidates the document. Increase the serial for every change. Reissue a full snapshot and preserve each continuing decision's original start. See [Signed ban lists](ban-lists.md) for the document limits and hub workflow.

Set `BAN_LISTS` to a comma-separated list of up to eight `issuer|pin|https-url` entries, or leave it empty. Each region chooses independently. A fourth field `|https-report-url` opts the issuer into receiving player-approved copies. The game offers the first active recipient with that field. A changed or expired recipient requires a new choice. Delivery is a bounded best-effort JSON POST with issuer, subject root if known, reason number, note, timestamp, verified chat and selected states. A delivery failure leaves the local case intact. Verified releases are cached locally, checked on startup and refreshed every 15 minutes. Invalid signatures, future releases, rollback and conflicting serials cannot replace the last valid copy.

## Remove an abusive public name

The [hub operator command](player-keys.md#require-a-new-name) uses the authorized
API identity. The following procedure also supports an independent name issuer.

Use a separate issuer key for this role. Configure its public pin in the hub's comma-separated `NAMES_ADMINS`. Obtain the account root and next revision from the current public directory. The command signs a removal and its public reason locally, submits it to the named TLS hub and prints the signed record only after confirmation.

```sh
java -cp "$jar" "$publisher" remove "$HOME/name-issuer" hub.example 7177 "$player_root" "$next_revision" "Offensive name"
```

The hub certificate must be trusted by the Java runtime and valid for that host. The reason is public, printable ASCII, 1 to 128 characters. The hub checks the pin and revision and publishes the signed journal entry. A successful removal lets the owner choose a replacement name immediately.

## Local fair play record

Staff with file access can inspect `scores["k:<public key>"]` in
`MODERATION_DIR/policy.json`. `registered` is the hub registration time
in Unix seconds, or first local sight for certificates with no timestamp.
`ageDays` shows whole days at the last update. Trust uses the current age.
`flags` counts observations, including unchecked claims. Only reviews
affect the report penalties. The server saves counts once a second.
