# Measuring relay and voice traffic

Run from the repository root with the Java 25 build. The default scenario takes 100
clients through TLS login, card exchange, room creation, movement and authenticated UDP
voice. The test starts its own standalone server on IPv4 loopback with temporary keys
under `services/api/build`. It has no remote target and uses no production accounts.
The fixture allows 104 connections and 13 rooms on its single loopback address.
Other rate limits use stock settings. Allow at least 512 open file descriptors.

```sh
./gradlew --max-workers=4 :api:relayLoad
./gradlew --max-workers=4 :api:relayLoad --args="100 4 4"
./gradlew --max-workers=4 :api:relayLoad --args="100 4 4 voice"
```

The arguments are players (2, 8, 24 or 100), speakers per room (0 through 4) and
seconds (1 through 30). The optional fourth word `voice` omits movement. The default is
`100 2 4`. The 24-player run enables a wide test room for the benchmark process only.
A 100-player run seats twelve rooms of eight and one room of four.

Each client sends one 48-byte movement update to its next seat every 40 ms. Speakers
also send a fixed 120-byte mono Opus tone every 40 ms. Listeners verify authentication,
the server-stamped sender, roster revision and encoded bytes before counting a delivery. The first second
warms the server. The sample excludes those sequence numbers and allows another
100 ms for in-flight deliveries. The denominator counts expected recipient copies.
Partial delivery remains visible in the output. A missing path or invalid frame fails the run.

## Short run on the shared Mac

Apple silicon, Darwin 27.2.0, JDK 25.0.2, loopback, two Netty workers, four processors
visible to the test JVM. These are individual samples with other work running on the
machine. Rates below count voice only, including IPv4 and UDP. CPU includes the movement
and path checks in each combined run.

| Arguments | Movement received | Voice received | In Mbit/s | Out Mbit/s | Voice out/s | Server % core | Client % core each |
|---|---:|---:|---:|---:|---:|---:|---:|
| `8 2 4` | 800/800 | 1,400/1,400 | 0.078 | 0.554 | 350.0 | 2.82 | 0.233 |
| `8 4 4` | 800/800 | 2,800/2,800 | 0.155 | 1.109 | 700.0 | 3.69 | 0.246 |
| `24 4 3` | 1,800/1,800 | 6,900/6,900 | 0.155 | 3.642 | 2,299.2 | 7.73 | 0.169 |
| `100 2 4` | 10,000/10,000 | 17,400/17,400 | 1.009 | 6.890 | 4,349.8 | 14.88 | 0.094 |
| `100 4 4` | 10,000/10,000 | 34,800/34,800 | 2.017 | 13.779 | 8,699.1 | 18.97 | 0.134 |
| `100 4 4 voice` | off | 34,800/34,800 | 2.017 | 13.777 | 8,697.9 | 13.50 | 0.085 |

A sender uses 22 header bytes, 16 tag bytes, 8 voice metadata bytes, 120 Opus bytes
and 28 bytes for UDP and IPv4. That gives 194 bytes upstream and 198 per listener
with the server's four-byte sender id. At 25 Hz this costs 38.8 and 39.6 kbit/s
respectively. With 52 speakers, the smaller last room reduces total fan-out to
`(12 × 4 × 7 + 4 × 3) × 25 = 8,700` deliveries per second.

Server CPU sums thread CPU time for the game worker group over elapsed wall time,
where 100% means one core. The voice-only sample exceeded the 10% goal. It includes
UDP probes, routing and socket work. It excludes garbage collection, startup, TLS
login and the client loop. Client CPU is the one driving thread divided by bot count.
These Java clients generate packets without rendering, simulating game physics or
running the voice codec. The game's own no-render CPU budget needs a separate game run.

A repeat with checks for the exact movement sender and each speaker's room membership
received all 10,000 movement updates and 34,800 voice deliveries. With `100 4 4`, it
measured 13.780 Mbit/s out and 21.61% of one server core. With `100 4 4 voice`, it
measured 13.778 Mbit/s and 16.22%. Both samples exceeded the CPU target.

The `voice` run also times the Java ChaCha20-Poly1305 provider on 180-byte payloads
outside the server sample. The check uses a separate test key, the same header format
and fresh sequence numbers. After 5,000 warmup pairs, 10,000 round trips averaged
2.487 µs for encryption and 2.345 µs for decryption, including cipher setup. These
wall times exclude socket operations and are sensitive to scheduling.

A separate local `Login.consume` sample checks 100 valid proofs after 20 warmup attempts.
The two 100-client combined runs averaged 0.704 ms and 0.521 ms per proof. The timing
excludes proof creation, account lookup and network latency. Across the initial six runs the
mean for a batch ranged from 0.393 to 1.521 ms. The two repeats averaged 1.904 and
2.957 ms. The sub-millisecond target was inconsistent on this shared host.

## Pooled voice buffers on the same Mac

On 2026-12-22, Darwin 27.2.0 and JDK 25.0.2, the same 100-bot commands ran
before and after pooling. Each time is the command start in CST. The load
averages are the one, five and fifteen minute readings from `uptime` at start.
There were 52 speakers in 13 rooms, two Netty workers and four visible processors.

| Run | Start | Load averages | Movement | Voice | Out Mbit/s | Voice out/s | Server % core | Bot % core |
|---|---|---|---:|---:|---:|---:|---:|---:|
| Before, voice | 15:58:48 | 52.94 55.64 58.88 | off | 34,800/34,800 | 13.779 | 8,699.0 | 15.10 | 0.095 |
| Before, combined | 15:59:02 | 59.19 56.83 59.24 | 10,000/10,000 | 34,800/34,800 | 13.780 | 8,699.3 | 19.40 | 0.119 |
| After, voice | 15:59:29 | 58.92 56.97 59.22 | off | 34,800/34,800 | 13.761 | 8,687.4 | 14.84 | 0.083 |
| After, combined | 15:59:43 | 58.67 56.99 59.19 | 10,000/10,000 | 34,800/34,800 | 13.780 | 8,699.4 | 19.89 | 0.125 |

The router now borrows the input, decrypts into one pooled buffer with room for
the sender id and hands Netty a pooled wire buffer per listener. Sends reuse the
listener's cipher with a new nonce per datagram and flush once per audience.
Voice-only CPU fell by 0.26 percentage points and combined CPU rose by 0.49.
One pair of short samples under this load cannot establish a speedup. Voice
remains above the 10% goal.

## Two-client movement comparison

```sh
./gradlew --max-workers=4 :api:relayLoad --args="compare 3"
```

One sender and one receiver start a game on each transport in sequence. The tool
reports the largest gap between movement arrivals at the receiver. Both trials finish
by sending the same reliable game-over frame and checking every result byte. A
three-second Mac loopback sample received 75 of 75 movement frames in each trial.
The longest gaps were 45.62 ms on TCP and 40.97 ms on UDP. A repeat received
75/75 each with 65.20 ms and 46.71 ms gaps. All reliable results matched.
These are arrival intervals at a nominal 40 ms, before any client interpolation.

For the delayed trial use Linux with `iproute2`, `sch_netem`, a JDK and permission
to create a user and network namespace. Build the classpath on the host first.
The trial creates a fresh loopback device inside its own namespace. The delay and
loss apply there only and disappear when the process exits.

```sh
classpath="$(./gradlew --max-workers=4 -q :api:loadClasspath | tail -1)"
unshare --user --map-root-user --net sh -ec '
    ip link set lo up
    tc qdisc add dev lo root netem delay 50ms loss 2%
    exec java -XX:ActiveProcessorCount=4 -Dio.netty.eventLoopThreads=2 \
        -cp "$1" com.openrac.server.net.RelayLoad compare 10
' trial "$classpath"
```

Run several trials because loss is random. Check the longest intervals and matched
result for every pair. The Mac run had no loss injection. Linux netem and an actual
two-player game are separate release checks.

## Verification

`./gradlew --max-workers=4 :api:check :server:test` runs the JUnit suites. They include
login, cookie isolation, CSRF rotation, role enforcement, report decisions, metric
privacy, live chat and fixed protocol limits. PostgreSQL persistence tests use a
dedicated test database configured by `TEST_DATABASE_URL`, `TEST_DATABASE_USER` and
`TEST_DATABASE_PASSWORD`. When using a single-backend PGlite socket for isolated tests,
set `FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false` and use JDBC query options
`prepareThreshold=0&preferQueryMode=simple` to avoid sharing prepared statements across
the pool. A native PostgreSQL server can keep its defaults.

An optional browser run uses Playwright and a local Chromium installation. Set
`NODE_PATH` to the directory containing the installed `playwright` package and
`CHROMIUM` to the browser executable if using a system browser. Run
`./gradlew --max-workers=4 :api:test --tests '*NetworkTests*' -PbrowserCheck`.
It creates temporary operators and a local TLS server, enrolls their second factors,
checks owner and viewer access and saves desktop and phone screenshots to
`services/api/build/screens`. The browser accepts a temporary certificate only inside
this test fixture.
