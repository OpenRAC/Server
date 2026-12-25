# Database

The hub and [admin API](admin.md) share PostgreSQL. Only the hub runs Flyway at startup. Game servers learn who a player is through `HUB VERIFY` and
report finished games through `HUB RESULT`, so they need no database credentials.

## PostgreSQL

With `DATABASE_URL` set (`jdbc:postgresql://host:5432/openrac`, with `DATABASE_USER` and
`DATABASE_PASSWORD`), the hub keeps the accounts and stats in PostgreSQL, through a pool of
`DATABASE_POOL_SIZE` (8) connections. Docker Compose sets this up for you (see
[self-hosting.md](self-hosting.md#docker)).

## Migrations

On start the hub brings the schema up to date with the Flyway migrations in
`services/common/src/main/resources/db/migration`. A change gets a new `V<n>__<what>.sql`. Never edit an applied migration.

## Schema

`V1__accounts_and_sessions.sql`, then `V2__stats_ladder_and_history.sql`.
`V3__shared_rac3_family.sql` changes no table: it merges Up Your Arsenal's PAL and NTSC-U stats into
the family they share ([stats.md](stats.md#up-your-arsenals-shared-family)).

| Table | Columns |
|---|---|
| `accounts` | `id` bigint identity primary key, `name` text (unique on `lower(name)`), `password_hash` text nullable, `player_key` text nullable, `created_at` timestamptz, `last_login` timestamptz |
| `sessions` | `token_hash` text primary key (SHA-256 of the token), `account_id` bigint references `accounts` on delete cascade, `created_at`, `expires_at` timestamptz |
| `games` | `id` bigint identity primary key, `family`, `region`, `server`, `name` text, `mode`, `map`, `duration_seconds`, `winning_team` int, `ended_at` timestamptz; indexed on (`family`, `ended_at` desc) |
| `game_players` | (`game_id` references `games` on delete cascade, `slot` smallint) primary key, `account_id` bigint references `accounts` on delete set null (null: a guest), `name` text, `team`, `kills`, `deaths`, `score` int, `won` boolean |
| `player_stats` | (`account_id` references `accounts` on delete cascade, `family`) primary key, `games`, `wins`, `kills`, `deaths` int, `score` bigint, `updated_at`; added to with each `RESULT` |
| `ladder_stats` | (`account_id`, `family`, `ladder_type` int) primary key, `stats` int[] (up to 100), `updated_at`; the game's `LADDER_WRITE` rows |
| `career_stats` | (`account_id`, `family`) primary key, `stats` bytea (up to 256), `updated_at`; the game's `CAREER_WRITE` bytes |

What fills each table is in [accounts.md](accounts.md) and [stats.md](stats.md).

## Administration and telemetry

V4 adds the public player key, nullable password hash and signed `identity_log`. V5 adds the
following tables. Administrative times are UTC Unix milliseconds. API responses convert them
to ISO-8601. The hub loads active policy before accepting connections.

| Tables | Content |
|---|---|
| `admin_roles` | Account, role, grant time and optional legacy admin-only bcrypt hash |
| `admin_totp`, `admin_recovery_codes` | AES-GCM sealed seed, last accepted step and one SHA-256 digest per high-entropy recovery code |
| `admin_sessions` | Token digest, account, issue and last-use times, and whether the launcher signed. Revoking a role cascades to sessions |
| `admin_audit` | Permanent actor, action, target, reason, result, peer and timestamp. V6 rejects update, delete and truncate even for empty selections |
| `bans`, `mutes`, `player_notes` | Subject, actor, issue, expiry or revocation, affected channels and operator text |
| `admin_settings` | Single configuration row. Row locks serialize role and policy changes |
| `telemetry_minute`, `telemetry_hour` | UTC bucket, metric, dimension, label, total, sample weight and peak |
| `telemetry_events`, `player_activity` | Room and account event timelines, daily disc, version and mod observations |
| `telemetry_cursor` | V7 stores the hub boot id and event position transactionally with the aggregates |
| `match_history` | Completed observed matches, listing server, room, family, map, mode, start, end and participants |

The hub applies the following additional versions in numeric order. Version gaps are intentional.

| Version | Purpose |
|---|---|
| V20 | [Signed results](stats.md), deletion tombstones and the verified ranking |
| V30 | Per-server roles, scoped bans and mutes, action receipts, reports and appeals |
| V31 | Historical audit retention policy, superseded by V61 |
| V40 | [Signed list subscriptions](ban-lists.md), exceptions and revocations |
| V50 | [Fair-play evidence](admin.md#fair-play-and-evidence), reviews and registration-specific participation |
| V60 | [Social homes](SOCIAL_HOMES.md), encrypted inboxes and recovery state |
| V61 | Permanent statement-level protection against audit deletion |
| V62 | Optional signed match reference on retained fair-play events |
| V63 | Hub result receipts and conflicts grouped by signature, outcome and source, deleted with the indexed match |
| V64 | Legacy friendship pairs and the one-time import into signed social profiles |
| V65 | Game case number, grouping digest and private details linked to a single `player_reports` row. Expiry cascades to these details |

### Website accounts and staff

Follow the [upgrade sequence](self-hosting.md#upgrading-a-live-hub).
V66 allows a reserved account with both game credentials empty and adds
`MODERATOR` to the per-server ranks. A password and a player key still cannot
coexist on the game row. Binding updates that row in the identity transaction,
so the account id, grants and history survive.

V67 adds the following tables. Times are Unix milliseconds except the name holds.

| Tables | Contents |
|---|---|
| `web_credentials`, `web_codes` | Website bcrypt verifier and one digest per unused player recovery code |
| `web_sessions` | SHA-256 digest, display id, account, sign-in method, issue and expiry times |
| `web_profiles` | Profile, last seen and match visibility, leaderboard opt-in and biography |
| `web_holds` | Previous unbound names, account id and release time in Unix seconds, retained across deletion |
| `staff_policy` | One row per explicit appointment, comma-separated scope digests (empty for every official region), expiry (zero for permanent) |
| `staff_history` | Actor, role or revocation, scope, end and change time. Imported appointments have actor `LEGACY` |
| `player_appeals` | One appeal per sanction including message, decision and reviewer |

V68 links targeted game bans to numeric accounts in `sanction_accounts`. This
lets the player appeal a device restriction without publishing its identifier.
Player credentials, sessions and privacy rows cascade on account deletion.
Historical sanctions, appeals, grants and the permanent audit retain numeric ids.
The signed name journal and retained match records have their own lifetime.

V69 restores successful website sign-in times from the audit for unbound
accounts and indexes reservations for a bounded scan. The hub checks at
most 32 accounts per minute. The cutoff is 30 days after `last_login` or
`created_at`. Only accounts with a website verifier and neither a legacy
password nor a key qualify. Signed history protects all bindings and clan
members. Staff assignments, results, bans and targeted sanctions also
prevent removal. Automatic removal creates no hold.

V70 adds `result_weights`. Each new signed match can have one mask of
young opponents. Deleting the match deletes the mask. Older results keep
their [original scoring rules](stats.md).

V72 gives `verified_rankings` a `family`, part of its key, so that each online
game has a ladder. The migration drops the rows, which the hub writes again from
`signed_results` when it starts.

### Upgrading from either V69

The sequence after V68 is `V69__idle_reservations.sql`, then
`V70__result_weights.sql`. Both SQL files retain their original checksums.

| Existing history | What the hub does on startup |
|---|---|
| V68 or earlier | Applies all pending migrations in numeric order |
| V69 idle reservations | Applies V70 and keeps the existing sign-in times |
| V69 result weights | Recognizes the original successful script by name and checksum, renumbers its Flyway entry to V70 and fills the V69 gap. The installation rank, time and masks survive |
| Both current versions | Validates both and continues with any newer migrations |

The weights-first upgrade also resumes if interrupted after renumbering.
The hub normally requires migrations in order. Only the recognized
weights-first history needs the earlier backfill. Leave validation enabled.
Investigate any other mismatch before starting the API. Never run a blanket
Flyway repair to resolve this collision.

### API grants

Give the API an independent database user in production. Grant reads on account,
game and signed result tables (including `result_receipts`, `verified_rankings`
and `result_weights`), UPDATE on `accounts.last_login` for unbound website
sign-ins, reads and writes on website credentials, codes, profiles, sessions, staff, appeals, sanction links,
administration, moderation, ban-list and telemetry tables, sequence usage
and only SELECT and INSERT on the audit. Social home rows stay private to the hub.
Keep DDL privileges on the hub. Back up PostgreSQL and the API identity together. Restrict
backups as carefully as the live data. See [retention](admin.md#telemetry-and-retention).

## In memory

Without `DATABASE_URL` the accounts and stats live in memory, which suits a LAN party, and are gone
when the hub stops (memory keeps totals and up to 1,000 scoreboards). The API creates an H2 database in process
with the administrative parts of the schema. All mode reads the co-located stores. Separate memory processes mirror
public directory records over ADMIN. Website reservations and initial binding run
at the hub. The hub rotates a page of unbound accounts each minute and
timestamps sign-ins itself. The API includes protected reservations in the
hub policy and keeps website sessions, codes, profile settings and staff
decisions in H2. Use combined mode for local trials and PostgreSQL for continuity
across restarts. Launcher approvals and registration puzzles always expire in RAM. The API never runs PostgreSQL migrations in either mode.

## Testing against PostgreSQL

See [development.md](development.md#tests).
