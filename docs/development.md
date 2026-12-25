# Development

Every change follows [CODING_CONVENTIONS.md](CODING_CONVENTIONS.md).

## Build and run

Java 25 is downloaded by Gradle if it is not installed.

```sh
./gradlew build                            # compile and run the tests
./gradlew :server:run --args="--mode all"  # a hub on 7177 and a game server on 7770, in memory
./gradlew :hub:run                         # only the hub, on 0.0.0.0:7177
./gradlew :server:run                      # only a game server on 7770, registering with hub.openrac.dev
```

Jars and Docker are in [self-hosting.md](self-hosting.md).

## Tests

`./gradlew build` runs every test. The PostgreSQL tests run only against a database you name, and
are skipped otherwise (`TEST_DATABASE_USER` defaults to `openrac`):

```sh
TEST_DATABASE_URL=jdbc:postgresql://localhost:5432/openrac_test TEST_DATABASE_PASSWORD=... ./gradlew test
```

For an embedded PostgreSQL server multiplexing several sockets onto one backend, export
`FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false` so Flyway holds a session advisory lock.
Use the default transaction lock on a normal PostgreSQL server. On macOS export
`JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=/tmp` to keep local socket names short.

A test sits in the package of the class it covers and is named after it (`<Class>Tests`).

| Module | What its tests cover |
|---|---|
| `:common` | The wire format byte by byte (`PacketCodecTests`), limits, TLS and signing, regions, the environment. `src/testFixtures` holds what every module's tests share: `EmbeddedPeer`, a peer on an embedded channel, and `TestKeys` |
| `:hub` | Whole conversations with a client and a game server. The memory and PostgreSQL stores run the same contract, so they behave alike |
| `:api` | What each route answers, who it refuses and what it audits. `RouteContractTests` lists every staff route |
| `:server` | Parties, lobby rooms, relays, voice, datagrams, resuming, moderation, menus and mod sets, as players see them |

Most tests run a service's real pipeline on Netty's `EmbeddedChannel`. A few start a
hub and a game server on real loopback sockets instead, linked as a region is, and take a few
seconds for the heartbeat.

## Checks

The checks below use Python 3. The key-login smoke test also needs TLS 1.3
and OpenSSL with Ed25519 support. Use a fresh disposable Compose project.

```sh
python3 scripts/check_conventions.py --all                  # every tracked file
python3 scripts/check_conventions.py --base origin/master    # the files this branch changed
python3 scripts/check_links.py                              # links and anchors in README.md and docs/
docker compose up -d --build --wait hub
# In a new disposable checkout set the public directory pin before starting the region.
pin=$(docker compose exec -T hub tail -c 32 /app/data/tls/hub/identity.pub | od -An -tx1 | tr -d ' \n')
printf 'NAMES_HUB_KEY=%s\nNAMES_INDEX=data/names.mv\n' "$pin" >> .env
docker compose up -d --wait
pins=$(mktemp -d)
docker compose cp hub:/app/data/tls/hub/public/cert.pem "$pins/hub.pem"
docker compose cp server:/app/data/tls/server/public/cert.pem "$pins/server.pem"
python3 scripts/smoke_test.py --hub-cert "$pins/hub.pem" --server-cert "$pins/server.pem"
```

`check_conventions.py` counts the rules of [CODING_CONVENTIONS.md](CODING_CONVENTIONS.md) that a
script can. On every Java file:

- `var` declarations, single statements in braces and `import static`;
- `//` comments over 12 words or three lines tall, and end-of-line comments anywhere but on fields
  and constants;
- classes and public or protected methods without JavaDoc. Test methods and `@Nested` test classes
  carry a `@DisplayName` instead.

On the services' own sources, which hold to the [layout](CODING_CONVENTIONS.md#architecture):

- SQL outside a `*Dao`;
- a setting read, or a numeric constant declared, outside a `*Constants` class;
- an API answer built as a loose map;
- a class written with its package instead of imported, and one-letter names;
- a class over 400 lines.

It refuses em dashes in any file, and in commit messages with `--commits BASE..HEAD`. The rest of
the self-check (a comment per branch, comments that restate their line, member order, reuse, wire
values in `:common`) still needs a reader.

`smoke_test.py` uses the public test player's start and claim on an empty
loopback hub. It signs separate challenges at the hub and the first registered
region, then compares account ids and names. Passing no certificates selects
the original legacy password and token flow. A key-enabled hub refuses that
form of registration. Use `--server-port` if the published game port differs
from the registration.

## CI and releases

Crow ([ci.openrac.dev](https://ci.openrac.dev)) runs the workflows in `.crow/`. A pull request
itself runs nothing. "Merge when checks succeed" on it puts it in the
[merge queue](https://git.openrac.dev/OpenRAC/merge-queue), which tests it together with `master` on
the branch `queue/master` and merges it when everything passes. A manual run tests any branch.

| Workflow | What it does |
|---|---|
| `build.yaml` | `./gradlew build` on JDK 25, against a `postgres:18` service so the PostgreSQL tests run. `check_tests_ran.py` fails it if any test was skipped. Then it starts the hub and a game server and runs `smoke_test.py` against them, printing their logs if it fails |
| `checks.yaml` | `check_conventions.py` on the files and commit messages since `master`, then on every file, and `check_links.py` |
| `image.yaml` | builds the `Dockerfile` |

The jobs are functions of `.crow/scripts/ci.sh`. CI does not run `docker compose`.

To run the PostgreSQL tests the way CI does:

```sh
docker run -d --rm --name openrac-test-db -p 5432:5432 -e POSTGRES_DB=openrac_test \
    -e POSTGRES_USER=openrac -e POSTGRES_PASSWORD=openrac postgres:18
TEST_DATABASE_URL=jdbc:postgresql://localhost:5432/openrac_test TEST_DATABASE_PASSWORD=openrac ./gradlew test
python3 scripts/check_tests_ran.py services/*/build/test-results/*/TEST-*.xml
```

Pushing a version tag (`git tag v1.2.0 && git push origin v1.2.0`) runs `release.yaml`: it builds
and tests, and attaches `openrac-hub-1.2.0.jar`, `openrac-server-1.2.0.jar` and their `SHA256SUMS` to
a release on git.openrac.dev. The image is a manual run on that tag with `IMAGE_TAG=v1.2.0`: it is
pushed to `git.openrac.dev/openrac/server` as `v1.2.0` and `latest`. Nothing is deployed: the servers are updated by
whoever runs them.

## Layout

```
build-logic/         Gradle convention plugins: java-conventions for every module, service-conventions for the three that run
gradle/              the wrapper and libs.versions.toml, the one list of dependency versions
scripts/             the jars' start scripts, operator commands and the checks
.crow/               the CI and release workflows, and scripts/ci.sh, which holds their jobs
.env.defaults        every setting and its default
docs/                one topic per file, and api/openapi.yaml, the API's contract
services/common/     :common, com.openrac.common
  net/codec/           framing, and the compressed messages of the operator link
  net/packets/         Packets and Opcodes, the wire's ids
  net/packets/out/     one class per outgoing packet
  net/packets/model/   RoutedPacket and the buffers, and the records packets carry, one package per subject
  net/netty/, limits/  the pipeline every TCP service shares, rate and connection limits
  net/datagrams/       the UDP kinds and layouts
  net/tls/             certificates, the listener that also takes clear text, the service's identity
  net/schema/          the checks on a game server's own menus
  database/            the pool, the query runner, and Daos and rows, one package per domain
  moderation/, model/  ban lists and policies, signed results and fair-play evidence
  ranking/             the ladder that signed results add up to
  system/              Environment, which loads the settings, and constants/
  utils/, utils/auth/  helpers, player and server keys, the signed login
  utils/logger/        the logger
  resources/db/migration/  the Flyway migrations
services/hub/        :hub, com.openrac.hub
  controllers/         accounts, statistics, the server list, the operator link
  directory/           the signed name directory
  social/              friends, blocks, clans and homes
  ranking/             signed results and the verified ranking
  website/, telemetry/ the website's accounts and approvals, the checks on a game server's reports
  database/            the hub's storage, on PostgreSQL or in memory
  net/                 its connection, handlers and packets
services/api/        :api, com.openrac.api
  controllers/         one per resource: its routes
  service/             the work behind them: staff, network, moderation, history and web
  model/               request/ and message/, the records of bodies in and out, and auth/
  net/http/            the route table, the router and the parsed request
  net/netty/, net/hub/ the HTTPS listener, the link to the hub
services/server/     :server, com.openrac.server
  controllers/         parties, sessions, chat, moderation, menus and the link to the hub
  game/                one package per subject: party, session, chat, voice, relay, match, integrity,
                       moderation, modset, fairplay, ui, room for what the online
                       games' relays share, and rac3 and rac4 for each game's own packets
  net/packets/         PacketRouter, game/in/ (players') and hub/in/ (the hub's)
  net/                 the listeners: game TCP and UDP, the mod store, discovery
  resources/ui/        the built-in menu descriptions
```

Every service also has `Engine`, its entry point, `system/constants/`, `tools/` for command-line
programs and `worker/` for background jobs. What belongs in which class is in
[CODING_CONVENTIONS.md](CODING_CONVENTIONS.md#class-roles).

## Adding a packet

Ids and opcodes are ordinals, so new values are only ever appended (see
[protocol.md](protocol.md#append-only)).

1. Append the packet to `Packets`, or the opcode to its enum in `Opcodes` (a new opcode enum gets a
   `get(int)` like the others).
2. Add the outgoing class in `services/common/src/main/java/com/openrac/common/net/packets/out/`,
   extending `OutgoingPacket`. A record it carries goes under `net/packets/model/`, in its subject's
   package.
3. Add an `Incoming<Name>Packet` for the side that takes it (`net/packets/game/in/` or
   `net/packets/hub/in/` on a game server, `net/packets/in/` on the hub) and register it in that
   side's `PacketRouter`. Say whether it is strict and give it a rate limit if a client can send it
   in a loop (see [limits.md](limits.md)). An opcode switch lives in that class, one private method
   per opcode. It reads the payload and calls a controller, which decides.
4. If shipped clients or servers would close on it, gate it: a new feature bit in
   `CapabilityConstants` that the sender offers in `UDP`, or a new client bit in `HELLO`.
5. Put sizes and limits in the subject's constants class, not in the packet.
6. Add its bytes to `PacketCodecTests` and a flow test beside the others.
7. Document it in [protocol.md](protocol.md), and its behaviour in the topic file it belongs to.

## Adding an API route

The website is the API's only client besides operators' own tools, so agree on the shape first.

1. Describe the route in [openapi.yaml](api/openapi.yaml): path, permission, body, answer and errors.
2. Write its queries in a `*Dao` ([Adding a table](#adding-a-table)).
3. Put the work in the resource's `*Service`. It takes the transaction and plain values, and never
   an HTTP type. A new service is built in its group's `*ServiceRegistry`.
4. Add the body as a `*Request` record in `model/request/`, with a `parse(RequestBody)` that refuses
   unknown fields, and the answer as a `*Response` record in `model/message/`, which implements
   `MessageResponse`. Its components are the JSON fields, and an absent one is null.
5. Declare the route in the resource's `*Controller`. A new controller is listed in
   `ControllerRegistry`.
6. Add a staff route's line to `RouteContractTests`, and test what it answers and who it refuses.

```java
@Override
public void register(RouteTable routes) {
    routes.add(Route.staff(HttpMethod.POST, "/v1/players/{player}/notes", "NOTES").requires(Role.Permission.NOTES).handle(this::handleAddNote));
}

private MessageResponse handleAddNote(ApiContext context) {
    NoteRequest body = NoteRequest.parse(context.getBody());
    notes.add(context.getSql(), context.getStaff(), context.getRequest().getId("player"), body.note());
    return new SuccessResponse();
}
```

`Route.staff` asks for a staff session. The website's own routes, under `/v1/web/`, use `Route.of`
with an `Access` that says whether a player must be signed in. The router checks all of it, and
writes the audit row under the name given last (`NOTES`). Work that is slow, such as hashing a
password or asking the hub, goes in `prepare` instead of `handle`, which runs before the transaction.

## Adding a table

1. Add a migration, `V<n>__<what>.sql`, in `services/common/src/main/resources/db/migration`, with a
   number above every other. An applied migration is never edited. The hub runs them on start.
2. Add a `*Row` record for a row and a `*Dao` with its statements, together in
   `com.openrac.common.database.<domain>`. When only one service will ever read the table they may
   live in that service's `database/`.
3. A Dao's methods are named for what they do (`insert`, `findByAccount`, `updateLogin`) and take and
   return rows. It holds no rules: those are the controller's or the service's.
4. The hub also runs without a database. What it stores is an interface there, with a `Postgres*Dao`
   and a `Memory*Dao`, and the same tests run against both.
5. The API's in-memory mode applies the migrations `Storage` lists to an embedded H2 database. Add
   yours when the API reads the table, in SQL both understand.
6. Document the table in [database.md](database.md), with the [grants](database.md#api-grants) the
   API's own database user needs.

```java
public final class PlayerNoteDao {
    private final Sql sql;

    public void insert(PlayerNoteRow row) {
        sql.update("INSERT INTO player_notes(account_id, actor, issued, note) VALUES (?, ?, ?, ?)", row.account(), row.actor(), row.issued(), row.note());
    }
}
```

A Dao is created over the caller's `Sql`: the open transaction, or the pool for a single statement.
