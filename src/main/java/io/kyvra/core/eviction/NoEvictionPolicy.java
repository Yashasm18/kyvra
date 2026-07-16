package io.kyvra.core.eviction;

/**
 * Default policy matching Redis's {@code noeviction}: never nominates a
 * victim, which makes the store reject writes once the memory budget is
 * exhausted instead of silently dropping data.
 */
public final class NoEvictionPolicy implements EvictionPolicy {

    @Override public void onTouch(String key)  { /* no tracking required */ }
    @Override public void onRemove(String key) { /* no tracking required */ }
    @Override public String selectVictim()     { return null; }
    @Override public void clear()              { /* stateless */ }
}
