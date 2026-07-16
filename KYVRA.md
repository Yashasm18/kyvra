# Kyvra — Complete Project Story

> The full build story, design rationale, roadmap, and interview talking points for Kyvra:
> a Redis-compatible in-memory key-value store written from scratch in pure Java, with zero dependencies.

---

## 1. The problem it solves (use case)

Modern applications need **microsecond-fast access to hot data** — user sessions, counters,
rate limits, leaderboards, cached query results. Relational databases are too slow for this
(disk-bound, milliseconds per query), so the industry puts an in-memory store like Redis in
front of them. Kyvra reimplements Redis's core from first principles to demonstrate exactly
how such a system works internally.

**Concrete use cases Kyvra handles today:**
- Session storage with automatic expiry: `SET session:abc userdata EX 3600`
- Atomic counters for rate limiting / analytics: `INCR api:calls:user42`
- Bounded-memory caching with LRU eviction: `--max-memory=64mb --eviction=lru`
- Crash-safe state: kill the process, restart, and every write is replayed from the journal

Because Kyvra speaks the real Redis wire protocol (RESP), **`redis-cli` connects to it
unmodified** — as does `telnet`/`nc` via inline commands.

---

## 2. How it is built — layer by layer

### Layer 1 — Networking (`java.nio`, reactor pattern)
Instead of one thread per connection (which dies at scale — 10,000 clients would mean
10,000 threads), Kyvra uses the **reactor pattern**: one acceptor thread takes new
connections and hands them round-robin to a small fixed pool of event-loop threads, each
running a `Selector` that monitors hundreds of sockets at once. A connection lives on one
thread forever (**thread confinement**), which is why its parser and write queue need no
locks. Back-pressure is handled correctly: writes are attempted eagerly, and only when the
kernel send buffer fills does the session register `OP_WRITE` and resume later. This is
literally how Netty, Nginx, and Redis itself work.

### Layer 2 — Protocol (RESP, incremental state machine)
TCP delivers bytes in arbitrary fragments — half a command, or fifty pipelined commands in
one read. The parser is a **resumable state machine**: it buffers bytes, attempts a parse,
and rewinds to a mark if input is incomplete, compacting consumed bytes so memory stays
bounded (with an 8 MB cap against hostile input). Bulk strings are length-delimited, so
values may safely contain `\r\n`. The unit tests feed a command **one byte at a time** to
prove resumability.

### Layer 3 — Storage (lock striping)
The keyspace is split into 2^n **shards** (default 16), each guarded by one `ReentrantLock`
protecting three structures that must change together: the hashmap, the LRU recency list,
and an estimated-memory counter. This is **lock striping** — the same idea inside
`ConcurrentHashMap`, built by hand because operations like `INCR` (read-parse-write) and
evict-until-under-budget need **multi-structure atomicity** that off-the-shelf concurrent
maps cannot provide. Critical sections are pure in-memory work — never I/O — so lock hold
times are nanoseconds and cross-shard contention is zero.

### Layer 4 — Eviction (exact O(1) LRU)
When memory is capped, the least-recently-used key is evicted in **O(1)** using a hashmap +
hand-rolled intrusive doubly linked list with sentinel head/tail nodes (which eliminate
every null check on unlink) — the classic "LRU Cache" interview problem, running in a live
server. It sits behind a **Strategy** interface (`EvictionPolicy`); the alternative
`noeviction` policy matches Redis's default by rejecting writes with an OOM error once over
budget, rolling back the offending write instead of silently dropping data.

### Layer 5 — Persistence (append-only file with group commit)
Every successful mutation is journaled to disk as RESP bytes, so restart = replay the file
through the **same parser and command pipeline** used for sockets — one format, one parser,
zero duplicated logic. Two subtle details:
- **Group commit:** command threads enqueue bytes and return immediately; a dedicated
  writer thread drains the queue in batches and issues **one `fsync` per batch**
  (default 50 ms window), amortizing the most expensive syscall in any write path — the
  same trade Redis makes with `appendfsync everysec`.
- **Time-correct replay:** `EXPIRE key 3600` journaled verbatim would restart the hour on
  every replay. Kyvra rewrites relative expiries to absolute timestamps (`PEXPIREAT`,
  `SET ... PXAT`) before journaling — verified by a test that inspects the journal bytes.

Journaling happens **after** a command succeeds, in one choke point inside
`CommandRegistry` — a write rejected by the eviction policy is never persisted. A shutdown
hook drains and fsyncs before exit via a poison-pill message.

### Layer 6 — Testing (zero dependencies, even here)
The test framework itself is hand-built: a ~60-line reflective `TestRunner` with a custom
`@Test` annotation. 23 tests cover byte-by-byte protocol fragmentation, pipelining, LRU
ordering and promotion, Redis-exact TTL semantics (`-1` / `-2`), eviction under memory
pressure, write rejection under `noeviction`, AOF replay across simulated restarts, and an
end-to-end race test of **8 concurrent clients hammering `INCR` over real sockets** proving
atomicity.

---

## 3. Everything used to build it

| Category | What was used |
|---|---|
| Language | Java 21 (records, sealed interfaces, exhaustive switch, text blocks) |
| Networking | `java.nio` — `Selector`, `ServerSocketChannel`, `SocketChannel`, non-blocking I/O |
| Concurrency | `ReentrantLock` striping, `LongAdder`, `AtomicLong`, `BlockingQueue`, `ConcurrentLinkedQueue`, `ScheduledExecutorService`, thread confinement |
| Persistence | `FileChannel` + `force()` (fsync), append-only journaling, group commit |
| Data structures | Hand-rolled intrusive doubly linked list, hashmap-backed LRU, spread hashing |
| Design patterns | Reactor, Command, Strategy, sealed reply hierarchy, composition root, poison pill |
| Testing | Custom reflection-based framework (`@Test` annotation), unit + integration + race tests |
| Tooling | Plain `javac` + shell scripts — no Maven/Gradle, no external libraries at all |

---

## 4. Roadmap — improvements in order of impact

1. **AOF compaction** *(best next commit)*. The journal currently grows forever — SET the
   same key 1,000 times and all 1,000 lines replay on restart. Fix: periodically snapshot
   only the live entries into a fresh log and swap files atomically. The hook already
   exists (`Shard.forEachLive`). The most "senior" improvement, because it shows awareness
   of the system's own weakness.
2. **More data types.** `HSET/HGET/HDEL` (hashes) or `LPUSH/RPUSH/LRANGE` (lists). The
   Command pattern means each new verb is one class + one registry line — proof the
   architecture paid off.
3. **GitHub Actions CI.** A workflow that runs `./run-tests.sh` on every push, earning a
   green "build passing" badge on the README — a signal of professional workflow.
4. **Demo GIF in the README** showing `redis-cli` connecting to Kyvra, plus kill-and-restart
   proving AOF recovery. Visual proof in the first five seconds.
5. **Smaller polish:** `SETNX`/`GETSET`, a 5-line `Dockerfile`, pipelined benchmarking.

Spread these as commits over 2–3 weeks — sustained history reads far better than one dump.

---

## 5. Honest scope (non-goals, stated deliberately)

Single node only (no replication/cluster), string values only (until #2 above), no AOF
rewrite yet (that *is* #1 above), no AUTH/TLS. Each is structured to land without touching
the networking or protocol layers — and being able to state a system's limits precisely is
itself an engineering signal.

---

## 6. The 30-second pitch

> "I built a Redis-compatible key-value store from scratch in pure Java — NIO event loops,
> lock-striped concurrency, O(1) LRU eviction, and crash-safe append-only persistence —
> with zero dependencies, including a hand-written test framework. redis-cli connects to it
> directly. The repo includes an architecture doc explaining every trade-off I took and the
> alternatives I rejected."

**Skills it evidences, mapped to what companies screen for:** DSA in production form (LRU,
hashing, linked lists) · concurrency (locks, atomics, thread confinement, `LongAdder`) ·
networking (TCP, non-blocking I/O, back-pressure) · systems thinking (durability-vs-latency
trade-offs, fsync batching) · design patterns used with reasons, not buzzwords.
