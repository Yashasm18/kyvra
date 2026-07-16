package io.kyvra.core;

import io.kyvra.core.eviction.EvictionPolicy;
import io.kyvra.server.ServerStats;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;

/**
 * One lock-protected partition of the keyspace.
 *
 * <p>All state — the hash map, the eviction policy's recency structures and
 * the memory counter — is guarded by a single {@link ReentrantLock}. Keeping
 * the critical sections tiny (pure in-memory work, no I/O) means contention
 * stays low even though the lock is coarse within the shard; concurrency
 * across the keyspace comes from having many shards (see
 * {@link ShardedDataStore}).</p>
 */
final class Shard {

    /**
     * Rough per-entry overhead in bytes (map node, entry object, headers).
     * Memory accounting here is an estimate for enforcing {@code max-memory},
     * not an exact heap measurement.
     */
    private static final long ENTRY_OVERHEAD = 96;

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, ValueEntry> map = new HashMap<>();
    private final EvictionPolicy eviction;
    private final long memoryBudget; // 0 = unlimited
    private final ServerStats stats;
    private long usedMemory;

    Shard(EvictionPolicy eviction, long memoryBudget, ServerStats stats) {
        this.eviction = eviction;
        this.memoryBudget = memoryBudget;
        this.stats = stats;
    }

    // ------------------------------------------------------------- operations

    /** @return the live value, or null if absent/expired (expired entries are reaped lazily). */
    String get(String key) {
        lock.lock();
        try {
            ValueEntry entry = liveEntry(key);
            if (entry == null) return null;
            eviction.onTouch(key);
            return entry.value();
        } finally {
            lock.unlock();
        }
    }

    /**
     * @param expireAtMillis absolute expiry, or {@link ValueEntry#NO_EXPIRY}
     * @return true if stored; false if rejected because the shard is out of
     *         memory and the eviction policy refused to free space
     */
    boolean set(String key, String value, long expireAtMillis) {
        lock.lock();
        try {
            ValueEntry existing = map.get(key);
            if (existing != null) {
                usedMemory -= sizeOf(key, existing.value());
                existing.setValue(value);
                existing.setExpireAt(expireAtMillis);
            } else {
                map.put(key, new ValueEntry(value, expireAtMillis));
            }
            usedMemory += sizeOf(key, value);
            eviction.onTouch(key);
            return enforceBudget(key);
        } finally {
            lock.unlock();
        }
    }

    boolean delete(String key) {
        lock.lock();
        try {
            ValueEntry removed = map.remove(key);
            if (removed == null) return false;
            usedMemory -= sizeOf(key, removed.value());
            eviction.onRemove(key);
            return true;
        } finally {
            lock.unlock();
        }
    }

    boolean exists(String key) {
        lock.lock();
        try {
            return liveEntry(key) != null;
        } finally {
            lock.unlock();
        }
    }

    /** @return true if the key exists and its expiry was set. */
    boolean expireAt(String key, long expireAtMillis) {
        lock.lock();
        try {
            ValueEntry entry = liveEntry(key);
            if (entry == null) return false;
            entry.setExpireAt(expireAtMillis);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** @return true if the key existed and had an expiry that was removed. */
    boolean persist(String key) {
        lock.lock();
        try {
            ValueEntry entry = liveEntry(key);
            if (entry == null || !entry.hasExpiry()) return false;
            entry.clearExpiry();
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * @return remaining TTL in millis; -1 if no expiry; -2 if the key is absent
     *         (mirrors Redis semantics)
     */
    long ttlMillis(String key) {
        lock.lock();
        try {
            ValueEntry entry = liveEntry(key);
            if (entry == null) return -2;
            if (!entry.hasExpiry()) return -1;
            return Math.max(0, entry.expireAtMillis() - System.currentTimeMillis());
        } finally {
            lock.unlock();
        }
    }

    /** Atomic add on an integer-valued key. @throws NumberFormatException if not an integer. */
    long incrBy(String key, long delta) {
        lock.lock();
        try {
            ValueEntry entry = liveEntry(key);
            long current = (entry == null) ? 0 : Long.parseLong(entry.value());
            long updated = Math.addExact(current, delta);
            String newValue = Long.toString(updated);
            if (entry == null) {
                set(key, newValue, ValueEntry.NO_EXPIRY);
            } else {
                usedMemory += (long) newValue.length() * 2 - (long) entry.value().length() * 2;
                entry.setValue(newValue);
                eviction.onTouch(key);
            }
            return updated;
        } finally {
            lock.unlock();
        }
    }

    /** Atomic append; creates the key if missing. @return new length. */
    long append(String key, String suffix) {
        lock.lock();
        try {
            ValueEntry entry = liveEntry(key);
            if (entry == null) {
                set(key, suffix, ValueEntry.NO_EXPIRY);
                return suffix.length();
            }
            String updated = entry.value() + suffix;
            usedMemory += (long) suffix.length() * 2;
            entry.setValue(updated);
            eviction.onTouch(key);
            return updated.length();
        } finally {
            lock.unlock();
        }
    }

    int size() {
        lock.lock();
        try {
            return map.size();
        } finally {
            lock.unlock();
        }
    }

    long usedMemory() {
        lock.lock();
        try {
            return usedMemory;
        } finally {
            lock.unlock();
        }
    }

    void clear() {
        lock.lock();
        try {
            map.clear();
            eviction.clear();
            usedMemory = 0;
        } finally {
            lock.unlock();
        }
    }

    /** Snapshots live keys into {@code sink} (used by KEYS). */
    void collectKeys(List<String> sink) {
        long now = System.currentTimeMillis();
        lock.lock();
        try {
            for (Map.Entry<String, ValueEntry> e : map.entrySet()) {
                if (!e.getValue().isExpired(now)) sink.add(e.getKey());
            }
        } finally {
            lock.unlock();
        }
    }

    /** Visits up to {@code limit} entries, reaping expired ones (active expiry). */
    int sweepExpired(int limit) {
        long now = System.currentTimeMillis();
        int reaped = 0;
        lock.lock();
        try {
            Iterator<Map.Entry<String, ValueEntry>> it = map.entrySet().iterator();
            int visited = 0;
            while (it.hasNext() && visited < limit) {
                Map.Entry<String, ValueEntry> e = it.next();
                visited++;
                if (e.getValue().isExpired(now)) {
                    usedMemory -= sizeOf(e.getKey(), e.getValue().value());
                    eviction.onRemove(e.getKey());
                    it.remove();
                    reaped++;
                    stats.keyExpired();
                }
            }
        } finally {
            lock.unlock();
        }
        return reaped;
    }

    /** Streams live (key, entry) pairs to {@code consumer} — used to snapshot for AOF-style dumps. */
    void forEachLive(BiConsumer<String, ValueEntry> consumer) {
        long now = System.currentTimeMillis();
        List<Map.Entry<String, ValueEntry>> copy;
        lock.lock();
        try {
            copy = new ArrayList<>(map.entrySet());
        } finally {
            lock.unlock();
        }
        for (var e : copy) {
            if (!e.getValue().isExpired(now)) consumer.accept(e.getKey(), e.getValue());
        }
    }

    // --------------------------------------------------------------- internal

    /** Must be called with the lock held. Reaps the entry if it has expired. */
    private ValueEntry liveEntry(String key) {
        ValueEntry entry = map.get(key);
        if (entry == null) return null;
        if (entry.isExpired(System.currentTimeMillis())) {
            map.remove(key);
            usedMemory -= sizeOf(key, entry.value());
            eviction.onRemove(key);
            stats.keyExpired();
            return null;
        }
        return entry;
    }

    /**
     * Evicts until back under budget. Must be called with the lock held.
     *
     * @param justWritten the key that triggered enforcement — if the policy
     *        cannot free enough space, this write is rolled back
     * @return true if the write survives, false if it was rejected
     */
    private boolean enforceBudget(String justWritten) {
        if (memoryBudget <= 0) return true;
        while (usedMemory > memoryBudget) {
            String victim = eviction.selectVictim();
            if (victim == null) {                 // policy refuses to evict
                ValueEntry rejected = map.remove(justWritten);
                if (rejected != null) {
                    usedMemory -= sizeOf(justWritten, rejected.value());
                    eviction.onRemove(justWritten);
                }
                return false;
            }
            ValueEntry evicted = map.remove(victim);
            eviction.onRemove(victim);
            if (evicted != null) {
                usedMemory -= sizeOf(victim, evicted.value());
                stats.keyEvicted();
            }
            if (victim.equals(justWritten)) return false; // the new key itself was the LRU victim
        }
        return true;
    }

    private static long sizeOf(String key, String value) {
        return ENTRY_OVERHEAD + (long) key.length() * 2 + (long) value.length() * 2;
    }
}
