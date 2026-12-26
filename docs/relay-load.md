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
`100 2 4`. The benchmark sets the RAC3 family cap to 24 and advertises width 24 for
the 24-player run. Smaller rooms advertise width eight.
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

## Whole matches

`movementLoad` plays matches the way the game does: every player sends movement and events to all
others, with acks and repeats over UDP, reliable events over TCP and a line that can lose, delay and
shuffle datagrams. The server runs in a process of its own, so its CPU and memory are its own.
The tables below record earlier runs. Their scheduler delay was sampled once per batch.
New runs measure each task when it executes and report zero delay for an empty histogram.
Read the arrival count alongside each percentile.

```sh
./gradlew :api:movementLoad --args="players=24 line=2,45,15"
```

| Option | Default | Meaning |
|---|---|---|
| `rooms`, `players`, `width` | 1, 24, 8 or 24 | rooms, players in each, slots of a room |
| `compact` | false | movement in its [short form](protocol.md#short-movement) |
| `near` | 23 | how many others each player wants at the full rate |
| `speakers` | 0 | players who talk, in each room |
| `warmup`, `seconds` | 5, 20 | before the measuring, and how long it lasts |
| `line`, `bad` | `0,0,0`, none | loss in percent, delay and jitter in ms, each way; `bad` is the second player's alone |
| `hitch` | `0,0` | how many ms longer every line takes, and for how many ms, two seconds before the measuring |
| `kilobits` | 0 | what each player's line carries a second each way, 0 for anything; more has to wait and is lost after half a second |
| `movement` | made up | a recording of a real player to send instead: `<ms> <channel> <hex>` in each line |
| `jar`, `processors` | this checkout, 4 | the server to start and the processors it may use |
| `server`, `certificate` | none | a running server on this network instead |
| `first`, `seed`, `output` | 1, 1, none | the first bot's number, the random numbers and a JSON file for the results |

A comparison plays both versions in turn, three times each by default, and prints the medians with
the least and the most. It discards runs whose players were themselves more than 5 ms late, as they
say more about the machine than about the server.

```sh
./gradlew :server:buildServerJar :api:loadFiles
python3 scripts/compare_load.py --load services/api/build/load --before old/openrac-server.jar \
    --after services/server/build/libs/openrac-server-1.0.0.jar \
    players=2 and players=8 and players=24 and players=24 line=2,45,15
```

The tables below are from 2026-12-25, on one Linux machine (32 threads, JDK 25.0.2) that also ran
other work, so a change of the CPU within a third is noise. "Bad" is `line=2,45,15`. Each cell is
before → after, the median of three runs. Down is what one player receives.

### Before any of it

Left is the server before rooms of 24 were the default, right with them. Up to eight players nothing
differs. In a room of 24 the left one lost a fifth of the events (78 % arrived), because it knew no
players past the sixteenth.

| Players | Line | Server CPU, % | Down, datagrams/s | Down, kbit/s | Movement p95, ms |
|---|---|---:|---:|---:|---:|
| 2 | bad | 11.3 → 11.6 | 61.4 → 61.4 | 118.5 → 118.6 | 118.4 → 118.2 |
| 8 | bad | 15.2 → 18.7 | 432.4 → 432.8 | 836.8 → 837.4 | 117.6 → 117.6 |
| 24 | good | 23.3 → 28.4 | 735.9 → 751.0 | 825.7 → 849.0 | 17.2 → 17.2 |
| 24 | bad | 33.6 → 31.5 | 729.4 → 744.7 | 1,412.4 → 1,471.9 | 134.1 → 133.9 |
| 4 rooms of 24 | good | 48.9 → 57.6 | 736.2 → 751.0 | 827.6 → 851.1 | 17.3 → 17.5 |

### Movement of several players in one datagram

In parties of more than eight, movement waits up to 4 ms for that of others to the same player.

| Players | Line | Server CPU, % | Down, datagrams/s | Down, kbit/s | Movement p95, ms |
|---|---|---:|---:|---:|---:|
| 2 | good | 9.8 → 10.8 | 62.4 → 62.4 | 68.5 → 68.5 | 0.9 → 1.0 |
| 8 | good | 21.2 → 22.1 | 438.5 → 438.5 | 485.3 → 485.9 | 1.0 → 1.2 |
| 24 | good | 26.0 → 29.5 | 751.0 → 229.9 | 849.2 → 493.8 | 17.2 → 21.2 |
| 2 | bad | 9.5 → 13.6 | 61.7 → 59.8 | 118.9 → 115.7 | 118.2 → 118.5 |
| 8 | bad | 12.2 → 15.7 | 432.9 → 421.1 | 837.7 → 815.8 | 117.6 → 117.7 |
| 24 | bad | 25.6 → 23.9 | 744.8 → 237.6 | 1,470.3 → 1,102.3 | 133.8 → 136.5 |

### The short form of movement

Left is the table above's right side. Right are the same players with `compact=true near=8`: each
wants eight others at the full rate, 60 samples a second, and gets whole packets, 15 a second, from
the rest. The delay is that of the wanted ones. Nothing is lost of the others.

| Players | Line | Server CPU, % | Up, kbit/s | Down, datagrams/s | Down, kbit/s | Movement p95, ms |
|---|---|---:|---:|---:|---:|---:|
| 2 | good | 15.8 → 18.4 | 68.5 → 62.8 | 62.4 → 62.4 | 68.5 → 59.3 | 2.1 → 2.4 |
| 8 | good | 31.3 → 27.5 | 105.0 → 69.2 | 438.5 → 438.5 | 485.9 → 420.3 | 2.1 → 1.3 |
| 24 | good | 38.2 → 38.8 | 105.3 → 85.3 | 233.9 → 231.3 | 497.2 → 409.6 | 21.2 → 4.9 |
| 4 rooms of 24 | good | 100.1 → 101.7 | 105.3 → 85.3 | 216.7 → 224.0 | 489.6 → 405.9 | 23.3 → 6.4 |
| 2 | bad | 14.2 → 14.7 | 121.1 → 106.2 | 59.8 → 60.0 | 115.6 → 98.1 | 118.3 → 118.8 |
| 8 | bad | 12.8 → 13.3 | 153.1 → 108.6 | 421.0 → 421.2 | 816.4 → 690.2 | 117.7 → 117.7 |
| 24 | bad | 55.5 → 51.5 | 130.9 → 125.9 | 236.8 → 225.5 | 1,105.2 → 866.2 | 139.4 → 122.3 |

### Lines that fill up

Before, each player's movement had a judgement of its own, and one late episode took the spare parts
away for a minute. Now all acks of a recipient [judge its line together](protocol.md#repeated-movement),
it gets less in two steps and everything back in as many of ten seconds. Both sides call a line full
only when its acks are 100 ms late for a whole second. At 60 and 150 ms, jitter and loss alone passed
for a full line: a simulation of one line of 50 ± 30 ms with 3 % loss did so in 3 to 60 of 60 runs, and
in none with the longer time. It
finds a full line about a second later for that.

All rows have `compact=true near=8 warmup=8`. They ran on another Linux machine (64 threads, JDK
25.0.5) that also played matches for other tests, and runs whose players were late were played again.

| Players | Line | Down, kbit/s | Movement that arrived, % | Movement p50, ms | Movement p95, ms | Event p50, ms |
|---|---|---:|---:|---:|---:|---:|
| 2 | good | 59.2 → 59.2 | 100 → 100 | 1.1 → 1.2 | 1.7 → 1.8 | 1.5 → 1.5 |
| 8 | good | 421.9 → 421.8 | 100 → 100 | 0.7 → 0.7 | 1.7 → 1.9 | 1.2 → 1.2 |
| 24 | good | 408.0 → 408.1 | 100 → 100 | 3.7 → 3.5 | 6.2 → 5.8 | 1.8 → 1.7 |
| 2 | bad | 98.0 → 97.8 | 100 → 100 | 107.4 → 107.4 | 118.9 → 119.1 | 104.0 → 104.7 |
| 8 | bad | 691.1 → 690.4 | 100 → 100 | 106.9 → 106.9 | 118.3 → 118.3 | 104.5 → 104.1 |
| 24 | bad | 866.8 → 867.6 | 100 → 100 | 110.2 → 110.2 | 122.3 → 122.6 | 106.8 → 106.9 |
| 8 | `line=3,50,30` | 679.2 → 677.7 | 100 → 100 | 131.2 → 131.1 | 151.2 → 151.4 | 126.5 → 126.5 |
| 24 | `line=3,50,30` | 925.8 → 924.6 | 100 → 100 | 134.5 → 134.6 | 155.0 → 155.3 | 131.1 → 131.0 |
| 8 | `hitch=150,1000` | 421.4 → 421.4 | 100 → 100 | 0.7 → 0.7 | 1.6 → 1.6 | 1.0 → 1.1 |
| 24 | `hitch=150,1000` | 407.5 → 406.7 | 100 → 100 | 3.5 → 3.8 | 5.9 → 6.3 | 1.7 → 1.9 |
| 8 | `kilobits=350` | 1,757.5 → 269.6 | 98.75 → 99.80 | 571.5 → 25.6 | 793.8 → 535.4 | 522.5 → 10.9 |
| 24 | `kilobits=450` | 2,294.9 → 449.5 | 99.01 → 99.47 | 586.9 → 27.9 | 810.4 → 568.4 | 520.6 → 9.0 |
| 24 | `kilobits=350` | 2,344.9 → 318.8 | 98.01 → 99.47 | 618.3 → 49.4 | 892.4 → 542.2 | 528.7 → 12.7 |

Only lines that are really full change, and all of them for the better. In the other rows the runs of
both sides overlap, but for the events of two players on the bad line, which came 0.7 ms later. The
p95 of a full line is from the moments it is tried with more again, which come half as often each time.

### A receiver that stops reading

Movement over TCP is held while a connection takes no writes. This is the outbox alone, timed in a
JVM on an Apple silicon Mac: two seconds of whole packets come in, then the connection reads again.
Each cell is the median of three processes with 200 rounds each, before and after the held frames
were counted by player and shared a limit of 256.

| Players | Frames sent afterwards | Bytes | Time to hold one, µs |
|---|---:|---:|---:|
| 2 | 16 → 16 | 912 → 912 | 1.26 → 1.10 |
| 8 | 112 → 112 | 6,384 → 6,384 | 0.39 → 0.19 |
| 24 | 368 → 253 | 20,976 → 14,421 | 0.77 → 0.16 |

### A player who comes back

What eight real clients sent in a room of eight, with random input for a minute, given to the log
that a dropped player gets again. Rooms of 24 play the same recordings from other moments. A slot
waits for 120 seconds.

| Players | Away, s | Events that matter later | Lost before → after |
|---|---:|---:|---:|
| 2 | 119 | 310 | 0 → 0 |
| 8 | 119 | 1,020 | 0 → 0 |
| 24 | 30 | 700 | 0 → 0 |
| 24 | 60 | 1,448 | 58 → 0 |
| 24 | 90 | 2,147 | 755 → 0 |
| 24 | 119 | 2,868 | 1,478 → 0 |

### Several UDP sockets

One thread reads the UDP port. With `UDP_SOCKETS=4` Linux spreads the players over four. All rows are
matches of 24 with `compact=true near=8 seconds=12`, one socket → four.

| Rooms | Server CPU, % | Movement that arrived, % | Movement p95, ms | Event p99, ms |
|---:|---:|---:|---:|---:|
| 1 | 22.8 → 26.1 | 100 → 100 | 4.6 → 4.6 | 1.9 → 1.4 |
| 4 | 71.2 → 104.8 | 100 → 100 | 4.3 → 8.1 | 1.3 → 8.2 |
| 8 | 157.5 → 161.5 | 95.0 → 99.8 | 83.5 → 28.4 | 49.9 → 11.2 |

The last row has two runs that counted instead of three. A thread that wakes others costs more than it saves
until one alone is full, which is why one socket is the default.

### Measured and left as it is

Late repeats have 64 KiB and 160 KiB per second for all sources of a recipient. Three times as much
changes nothing for 24 players with `line=5,180,40 compact=true near=8`: 99.998 % of the far players'
movement arrives either way, p99 is 449.9 and 450.5 ms, and the line carries 1,941 and 1,907 kbit/s.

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
login, role enforcement, report decisions, metric privacy, live chat and fixed
protocol limits. PostgreSQL persistence tests use a
dedicated test database configured by `TEST_DATABASE_URL`, `TEST_DATABASE_USER` and
`TEST_DATABASE_PASSWORD`. When using a single-backend PGlite socket for isolated tests,
set `FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false` and use JDBC query options
`prepareThreshold=0&preferQueryMode=simple` to avoid sharing prepared statements across
the pool. A native PostgreSQL server can keep its defaults.
