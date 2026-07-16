# Kyvra Architecture

This document explains how Kyvra works and, more importantly, *why* each design was chosen over its alternatives.

## 1. Threading model: reactor, not thread-per-connection

**Total threads are fixed:** 1 acceptor + N I/O event loops (default `cores/2`) + 1 AOF writer + 1 expiry sweeper — regardless of whether 10 or 10,000 clients are connected.

- The acceptor blocks on `ServerSocketChannel.accept()` and hands each new socket to an event loop **round-robin** via a `ConcurrentLinkedQueue` + `Selector.wakeup()` (a selector blocked in `select()` can't see new registrations otherwise — a classic NIO pitfall).
- A connection is **pinned to one event loop for its whole life**. That thread confinement is what lets `ClientSession` hold a plain unsynchronized `RespParser` and write queue. This is the same trick Netty channels and Redis's event loop use.
- Writes are attempted eagerly; only when the kernel send buffer fills does the session register `OP_WRITE` and resume later — correct back-pressure without buffering unbounded data.

**Rejected alternative:** thread-per-connection (simpler, and fine with virtual threads on modern JDKs) — rejected because the point of this layer is to demonstrate the reactor pattern that real caches/proxies use.

## 2. Protocol: incremental RESP state machine

TCP is a byte stream: a request may arrive one byte at a time or fifty requests may arrive in one read. `RespParser` therefore:

- accumulates bytes in a growable buffer with independent read/write positions,
- attempts a parse on each feed; on incomplete input it **rewinds to a mark** and waits,
- compacts consumed bytes so memory stays bounded, and caps requests at 8 MB against hostile input.

Both wire formats Redis accepts are supported: RESP arrays of bulk strings (what `redis-cli`/Jedis send — bulk strings are *length-delimited*, so values may contain `\r\n`) and inline commands (so `telnet` works). The unit tests deliver a command **one byte per feed** to prove resumability.

## 3. Keyspace: lock striping

`ShardedDataStore` splits keys across 2^n `Shard`s by spread hash (`h ^= h >>> 16`, same idea as `ConcurrentHashMap`). Each shard owns one `ReentrantLock` guarding three structures that must stay mutually consistent:

1. the `HashMap<String, ValueEntry>`,
2. the eviction policy's recency structures,
3. the estimated-memory counter.

That co-maintenance requirement is exactly why a plain `ConcurrentHashMap` wasn't enough: `INCR` (read-parse-write), LRU touch + map read, and evict-until-under-budget all need multi-structure atomicity. Critical sections are pure in-memory work — never I/O — so lock hold times are nanoseconds and cross-shard contention is zero.

## 4. Eviction: exact LRU in O(1)

`LruEvictionPolicy` pairs a `HashMap<String, Node>` with an intrusive doubly linked list using **sentinel head/tail nodes** (which eliminate every null check on unlink):

- touch: unlink + splice behind head — O(1)
- victim: node before tail — O(1)

It sits behind a `Strategy` interface (`EvictionPolicy`), with `NoEvictionPolicy` matching Redis's default: when over budget with no victim available, the incoming write is **rolled back and rejected with an OOM error** rather than silently dropping data. Memory accounting is an explicit estimate (`96B overhead + 2 bytes/char`) — enforcing a budget needs consistency, not heap-exact numbers.

**Rejected alternative:** `LinkedHashMap(accessOrder=true)` does this in one line; hand-rolling it is the point, and the intrusive design also permits future O(1) mid-list ops that LinkedHashMap can't expose.

## 5. Expiry: lazy + active, like Redis

- **Lazy:** any lookup that finds an expired entry reaps it on the spot (under the shard lock).
- **Active:** `ExpiryManager` sweeps every shard on a fixed cadence, visiting a **bounded sample** (25 entries/shard) per pass, so keys never read again still die, and no sweep ever holds a lock long.

TTL replies follow Redis semantics exactly: `-1` = no expiry, `-2` = no such key.

## 6. Persistence: AOF with group commit

The journal *is* RESP: mutating commands are appended to `kyvra.aof` in the same encoding clients send, so **startup replay reuses the socket parser and the normal command pipeline** — one format, one parser, no duplicated logic.

- Command threads enqueue encoded bytes and return immediately; a dedicated writer thread drains the queue in batches and issues **one `fsync` per batch** (bounded by `--aof-fsync-ms`, default 50ms). This amortizes the most expensive syscall in any write path — the same trade as Redis's `appendfsync everysec`, bounding data loss to a small window while keeping writes fast.
- Journaling happens **after** a command succeeds, in one choke point inside `CommandRegistry` — a write rejected by the eviction policy is never persisted.
- **Time-correct replay:** `EXPIRE k 3600` journaled verbatim would restart the hour on every replay. The registry canonicalizes relative expiries to absolute ones (`PEXPIREAT`, `SET ... PXAT`) before journaling. This is verified by a test that inspects the journal bytes.
- Shutdown (hook on SIGTERM) drains and fsyncs before exit via a poison-pill message.

**Known limitation:** no AOF rewrite/compaction — the log grows forever. The fix (snapshot live entries via `Shard.forEachLive`, already implemented, into a fresh log) is the designed next milestone.

## 7. Command layer

Classic **Command pattern**: each verb is an object registered by name; `mutates()` marks it for journaling. Replies are a **sealed interface** (`Reply`) whose serializer switches exhaustively — adding a reply type without handling its encoding is a *compile-time* error, not a runtime surprise.

## 8. Observability

`INFO` reports uptime, connections, hit/miss ratio, expired/evicted counts, and memory estimate. Hot-path counters use `LongAdder` (per-thread cells, summed on read) instead of `AtomicLong`, which becomes a CAS contention point under multi-threaded load.
