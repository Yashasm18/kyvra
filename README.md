# Kyvra

![CI](https://github.com/Yashasm18/kyvra/actions/workflows/ci.yml/badge.svg)

![Kyvra demo](docs/demo.gif)

**An in-memory key-value store that speaks the Redis protocol — written from scratch in pure Java, with zero dependencies.**

Kyvra is a working, tested reimplementation of the core ideas inside Redis: a RESP protocol server on non-blocking NIO event loops, a lock-striped sharded keyspace, exact O(1) LRU eviction, two-pronged TTL expiry, and crash-safe append-only-file persistence with group-commit fsync. Everything — including the test framework — is built on the JDK alone.

```
$ ./run-server.sh --port=6380 --max-memory=64mb --eviction=lru
[kyvra] kyvra 1.0.0 listening on port 6380 | io-threads=4 shards=16 eviction=LRU aof=true

$ ./run-cli.sh
127.0.0.1:6380> SET user:1 yashas EX 3600
OK
127.0.0.1:6380> GET user:1
"yashas"
127.0.0.1:6380> TTL user:1
(integer) 3599
127.0.0.1:6380> INCR visits
(integer) 1
```

Because the wire format is real RESP, `redis-cli -p 6380` connects to Kyvra directly — and so does `nc`/`telnet`, via inline commands.

## Why this project

Frameworks hide the interesting parts. Kyvra deliberately rebuilds them:

| Concern | What Kyvra implements by hand |
|---|---|
| Networking | Boss/worker **reactor pattern** on `java.nio` — one acceptor, N selector event loops, thread-confined connection state, `OP_WRITE` back-pressure handling |
| Protocol | An **incremental RESP parser** (resumable state machine) that survives arbitrary TCP fragmentation and pipelined requests |
| Concurrency | **Lock striping** across 2^n shards; `LongAdder` hot-path stats; atomic `INCR` proven correct under 8 concurrent clients in tests |
| Data structures | **Exact LRU** via a hand-rolled intrusive doubly linked list + hash map (O(1) touch/evict), behind a Strategy interface |
| Expiry | Redis-style **lazy + active** TTL: dead entries reaped on read, plus a bounded background sweeper |
| Persistence | **Append-only file** journal with a batching writer thread and group-commit `fsync`; relative expiries rewritten to absolute (`EXPIRE` → `PEXPIREAT`) so replay after restart is time-correct |
| Design | Command pattern registry, sealed reply hierarchy with exhaustive switches, records, immutable config — modern Java 21 throughout |

## Supported commands

`SET` (with `EX`/`PX`/`PXAT`) · `GET` · `DEL` · `EXISTS` · `EXPIRE` · `PEXPIREAT` · `PERSIST` · `TTL` · `PTTL` · `KEYS` (glob) · `INCR` · `DECR` · `INCRBY` · `DECRBY` · `APPEND` · `STRLEN` · `DBSIZE` · `FLUSHALL` · `INFO` · `PING` · `ECHO` · `QUIT`

## Getting started

Requires JDK 17+ (developed on 21). No build tool, no dependencies:

```bash
./build.sh          # javac everything into out/
./run-tests.sh      # 23 tests: unit + persistence + live-socket integration
./run-server.sh     # start on :6380 (flags: --port --io-threads --shards
                    #   --max-memory --eviction=lru|noeviction --aof --data-dir)
./run-cli.sh        # interactive client
./run-bench.sh      # load generator: throughput + p50/p95/p99 latency
```

Sample benchmark, 8 clients × 10,000 synchronous SET+GET pairs, 64-byte values, on an Apple M1 (MacBook Air):

```
completed 160,000 ops in 1.32s -> 121,625 ops/sec (errors: 0)
latency per SET+GET pair: p50=0.11ms p95=0.21ms p99=0.33ms max=14.76ms
```

## Crash safety demo

```bash
./run-server.sh                      # SET some keys via the CLI...
kill <pid>                           # ...kill it
./run-server.sh
# [kyvra] replayed 6 commands from data/kyvra.aof   <- state is back
```

## Architecture

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full design: threading model, shard layout, protocol state machine, AOF format, and the trade-offs taken (and rejected) at each layer. For the full build story, roadmap, and design rationale, see [KYVRA.md](KYVRA.md).

```
client ──TCP──▶ acceptor ──▶ event loop (selector, 1 of N)
                                 │ RespParser (incremental)
                                 ▼
                          CommandRegistry ──▶ mutation? ──▶ AOF queue ─▶ writer thread ─▶ fsync
                                 │
                                 ▼
                        ShardedDataStore (2^n shards)
                        └─ Shard = lock + HashMap + LRU list + memory counter
                                 ▲
                     ExpiryManager (background sweep)
```

## Testing

Zero-dependency constraint includes tests: a ~60-line reflective `TestRunner` with a custom `@Test` annotation drives 23 tests, covering byte-level protocol fragmentation, LRU ordering, TTL semantics (`-1`/`-2` like Redis), eviction under memory pressure, write rejection under `noeviction`, AOF replay across simulated restarts, and end-to-end sessions over real sockets including an 8-thread atomic-increment race test.

## Non-goals (honest scope)

Single node only (no replication/cluster), string values only (no lists/hashes/sets yet), no AOF rewrite/compaction, no AUTH/TLS. These are the natural next milestones and the codebase is structured so each lands without touching the networking or protocol layers.

## License

MIT
