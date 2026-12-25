# Accounts

The hub owns one numeric id per player. A key, a website password and a staff
appointment can all refer to that id. A rename or first launcher binding
preserves friends, stats, clans, sanctions and roles. The game receives no
website password. See [storage](database.md#website-accounts-and-staff) and
[account packets](protocol.md#account-opcodes).

## Website sign-in

- Already playing with a key? Choose launcher sign-in. Open the link or type
  its eight characters in the launcher. Confirm the website origin, code and
  player there within two minutes. Check the network hint and approve
  only requests you started. You can then set a website password.
- New player? Check a name and register on the site. The hub uses the game's
  name rules and checks look-alikes again when reserving it. **Save the ten
  recovery codes** shown once. Sign in once with the exact spelling and
  password in the launcher to [bind a key](player-keys.md#binding-a-website-account).
  Until then the site shows the missing key and the name stays reserved.
- Website passwords require ten characters, fit in 72 UTF-8 bytes and exclude
  common passwords. The API uses bcrypt at `PASSWORD_COST`. No email is
  collected. A linked launcher or an unused recovery code can reset a lost
  password. An unbound player who loses both password and codes cannot recover
  through email. Regenerating codes replaces all ten. Staff authenticator
  recovery codes are separate.

The site server calls the private [v1 API](api/openapi.yaml) over verified TLS.
Keep the bearer and launcher polling credential server-side. Use Secure,
HttpOnly, SameSite cookies and replace the browser session at sign-in and
password change. Validate the browser origin before forwarding it to the API
as `Origin` on every change and launcher poll. See [configuration](configuration.md#administration).
Only the website token works on private player routes. A website sign-in alone
cannot open the [staff pages](admin.md#login-and-recovery). Once a key is linked, the password
alone cannot rename or delete the account, or start a staff sign-in.

A free name returns a five-minute ticket bound to its spelling and network.
For tickets and all request limits, one address means an IPv6 /64 or one
IPv4 address. The audit log keeps the full address.
Try decimal strings of one to twelve digits until the SHA-256 of UTF-8
`challenge:work` has 16 leading zero bits. Submit the exact strings. Each
attempt consumes the ticket. In ten minutes an address can try eight
registrations and 40 launcher starts. Each address can register at most five
accounts per 24-hour window. Failed registrations use only the short window. Password and recovery failures have
separate ten-minute windows. Each allows ten failures per name and address
pair, 100 per case-insensitive name and 40 per address. Success clears its
pair. Confirmation allows ten failures per signed-in account.
Missing names and bad passwords get the same sign-in error.
Name, pair and address windows each have 20,000 slots. The API keeps
16,384 puzzles separately. A full table drops the first entry due to expire.

Website sessions expire after 30 days. The API stores token digests and
returns separate ids for ending sessions. Changing or resetting a password
ends all previous website and staff sessions. So does removing a device or
recovering the account, since the lost device may have opened them.
Changing a password, replacing
codes or deleting an account needs the current password or a launcher
sign-in less than five minutes old.

### Keeping a website name

Sign in at least once every 30 days until you bind your launcher. The timer
starts at registration and restarts on successful sign-in, including recovery.
Reading a page with an existing session does not restart it. The optional
`nameReservedUntil` time in `GET /v1/web/me` shows the earliest release in UTC.
After that time the hub can delete an idle website-only account and free its
name immediately, without a hold. Binding a key ends this timer permanently.
Staff, clan members, players with results and accounts with a ban keep their names.

## Profile and history

Profiles start public and listed, with last seen public too, so the server list can name
its players. Match history starts private.
Each visibility choice can be public, friends or private. A public match omits
players whose profile or matches the viewer cannot see. A hidden match with no
visible players returns 404. Only listed public players contribute to player
and clan boards. Ranks are computed before filtering by name or tag.
The only season is `all`. Boards use verified results when present, otherwise
the hub's own scoreboards. Each online game has
[boards of its own](deadlocked.md#ladders). Memory mode retains up to 1,000 such games.
Website friendship changes are local home operations. They create no portable
device signatures. Social actions and installation listings need a bound key.

The server list shows the public player count and up to 32 names in
alphabetical order. Both profile and last seen must be visible to the
reader. Sign in to see friends who share those details. The roster shows
the account number, name, player tag, clan tag and staff badge. Guests
and hidden players contribute only to the existing total.

The sanctions page lists the player's own mutes and identifiable bans. Submit
one appeal per sanction. A shared address alone gives no right to another
player's history. Export includes the player's profile, stats, matches, social
lists, devices, session descriptions, sanctions and appeals. It excludes
credentials, recovery codes and other players' private data.

A website-only player can rename once in 30 days, undo that rename once
within the same interval or delete after confirmation.
A bound player finishes either request with the launcher's signed journal
operation. Remove staff access first. Deletion releases the account and keeps
its old spelling reserved for 30 days. Signed public history, prior results,
moderation decisions and the permanent audit have separate retention rules.
Only the weaker recovery methods require the 72-hour wait.

## Legacy game credentials

Key-enabled hubs accept existing password accounts over TLS for migration.
They disable first-login game registration. The flows below describe the
older protocol on a hub with key login disabled.

## Logging in

An available name registers on its first login (`ACCOUNT LOGIN`), and later
logins must give its password. The answer is `ACCOUNT LOGGED_IN`, whose created byte says whether
this login registered the name, or an `ERROR`:

- `WRONG_PASSWORD`: the account exists and the password is not its own.
- `INVALID_ACCOUNT`: a name or password the hub does not take.
- `TRY_LATER`: too many wrong passwords from the address, or the database is down.

Names are 1 to 16 printable ASCII characters with no space at either end, unique in any case;
passwords are 4 (`MIN_PASSWORD_LENGTH`) to 32 characters. Passwords are stored only as bcrypt hashes
(`PASSWORD_COST`, 10).

## Session tokens

A login hands out a random 256-bit session token, valid for `SESSION_DAYS` (30) or until
`ACCOUNT LOGOUT`; the hub stores only its SHA-256. A token longer than 64 characters closes the
connection.

## Proving a login to a game server

On a game server, the client sends `ACCOUNT TOKEN` with the token from the hub's `LOGGED_IN`. The
game server asks the hub (`HUB VERIFY`), and answers `ACCOUNT LOGGED_IN` with the account (and an
empty token) or `SESSION_INVALID`. When it has no link to the hub it answers `TRY_LATER`. A player
that sends no token plays under its `HELLO` name, as before accounts.

Game servers never see the database (see [database.md](database.md)).

## Limits

An address that sends `LOGIN_FAILURES` (10) wrong passwords waits out `LOGIN_WINDOW_SECONDS` (600)
with `TRY_LATER`. Hashing and database work runs on `ACCOUNT_THREADS` (4) threads. The hub's
request rates are in [limits.md](limits.md#the-hub).
