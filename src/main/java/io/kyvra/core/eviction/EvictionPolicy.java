package io.kyvra.core.eviction;

/**
 * Strategy interface for shard-level eviction.
 *
 * <p>Each shard owns one policy instance and invokes it strictly under the
 * shard lock, so implementations do not need their own synchronization.
 * The shard reports key touches and removals; when it is over budget it asks
 * the policy to nominate a victim.</p>
 */
public interface EvictionPolicy {

    /** A key was read or written — refresh its recency. */
    void onTouch(String key);

    /** A key was removed (deleted, expired, or evicted). */
    void onRemove(String key);

    /**
     * @return the key that should be evicted next, or {@code null} if this
     *         policy refuses to evict (writes will then be rejected).
     */
    String selectVictim();

    /** Forget all tracked keys (used by FLUSHALL). */
    void clear();
}
