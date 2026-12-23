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
`services/hub/src/main/resources/db/migration`. A change gets a new `V<n>__<what>.sql`. Never edit an applied migration.

## Schema

`V1__accounts_and_sessions.sql`, then `V2__stats_ladder_and_history.sql`.
`V3__shared_rac3_family.sql` changes no table: it merges Up Your Arsenal's PAL and NTSC-U stats into
the family they share ([stats.md](stats.md#up-your-arsenals-shared-family)).

| Table | Columns |
|---|---|
| `accounts` | `id` bigint identity primary key, `name` text (unique on `lower(name)`), `password_hash` text, `created_at` timestamptz, `last_login` timestamptz |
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
| `admin_roles` | Account, role, grant time and optional admin-only bcrypt hash for key accounts |
| `admin_totp`, `admin_recovery_codes` | AES-GCM sealed seed, last accepted step and one SHA-256 digest per high-entropy recovery code |
| `admin_sessions` | Token digest, account, issue and last-use times. Revoking a role cascades to sessions |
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

Give the API an independent database user in production. Grant reads on account, game and signed result
tables, reads and writes on administration, moderation, ban-list and telemetry tables, sequence usage
and only SELECT and INSERT on the audit. Social home rows stay private to the hub.
Keep DDL privileges on the hub. Back up PostgreSQL and the API identity together. Restrict
backups as carefully as the live data. See [retention](admin.md#telemetry-and-retention).

## In memory

Without `DATABASE_URL` the accounts and stats live in memory, which suits a LAN party, and are gone
when the hub stops (memory keeps totals and up to 1,000 scoreboards). The API creates an H2 database in process
with the administrative parts of the schema. All mode reads the co-located stores. Separate memory processes mirror
public directory records over ADMIN. The API never runs PostgreSQL migrations in either mode.

## Testing against PostgreSQL

See [development.md](development.md#tests).
