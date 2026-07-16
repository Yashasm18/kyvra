package io.kyvra.core;

import io.kyvra.config.ServerConfig;
import io.kyvra.core.eviction.EvictionPolicy;
import io.kyvra.core.eviction.LruEvictionPolicy;
import io.kyvra.core.eviction.NoEvictionPolicy;
import io.kyvra.server.ServerStats;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * The keyspace, partitioned into 2^n independently locked {@link Shard}s.
 *
 * <p>Lock striping: a key is routed to its shard by a spread hash, so threads
 * touching different shards never contend. This is the same core idea behind
 * {@code ConcurrentHashMap}, implemented explicitly here because each shard
 * must atomically co-maintain three structures (map, LRU list, memory count).</p>
 */
public final class ShardedDataStore {

    private final Shard[] shards;
    private final int mask;

    public ShardedDataStore(ServerConfig cfg, ServerStats stats) {
        this.shards = new Shard[cfg.shards()];
        this.mask = cfg.shards() - 1;
        long perShardBudget = cfg.maxMemoryBytes() == 0 ? 0
                : Math.max(1, cfg.maxMemoryBytes() / cfg.shards());
        Supplier<EvictionPolicy> policy = switch (cfg.eviction()) {
            case LRU        -> LruEvictionPolicy::new;
            case NOEVICTION -> NoEvictionPolicy::new;
        };
        for (int i = 0; i < shards.length; i++) {
            shards[i] = new Shard(policy.get(), perShardBudget, stats);
        }
    }

    private Shard shardFor(String key) {
        int h = key.hashCode();
        h ^= (h >>> 16); // spread high bits into low bits, like j.u.c does
        return shards[h & mask];
    }

    public String  get(String k)                        { return shardFor(k).get(k); }
    public boolean set(String k, String v, long expAt)  { return shardFor(k).set(k, v, expAt); }
    public boolean delete(String k)                     { return shardFor(k).delete(k); }
    public boolean exists(String k)                     { return shardFor(k).exists(k); }
    public boolean expireAt(String k, long ts)          { return shardFor(k).expireAt(k, ts); }
    public boolean persist(String k)                    { return shardFor(k).persist(k); }
    public long    ttlMillis(String k)                  { return shardFor(k).ttlMillis(k); }
    public long    incrBy(String k, long delta)         { return shardFor(k).incrBy(k, delta); }
    public long    append(String k, String suffix)      { return shardFor(k).append(k, suffix); }

    public long size() {
        long total = 0;
        for (Shard s : shards) total += s.size();
        return total;
    }

    public long usedMemory() {
        long total = 0;
        for (Shard s : shards) total += s.usedMemory();
        return total;
    }

    public void flushAll() {
        for (Shard s : shards) s.clear();
    }

    public List<String> keys() {
        List<String> all = new ArrayList<>();
        for (Shard s : shards) s.collectKeys(all);
        return all;
    }

    public int sweepExpired(int perShardLimit) {
        int reaped = 0;
        for (Shard s : shards) reaped += s.sweepExpired(perShardLimit);
        return reaped;
    }

    public void forEachLive(BiConsumer<String, ValueEntry> consumer) {
        for (Shard s : shards) s.forEachLive(consumer);
    }
}
