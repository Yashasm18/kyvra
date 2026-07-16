package io.kyvra.tests;

import io.kyvra.core.eviction.LruEvictionPolicy;
import io.kyvra.testing.Test;

import static io.kyvra.testing.Assert.*;

public class LruEvictionTest {

    @Test
    public void victimIsLeastRecentlyUsed() {
        var lru = new LruEvictionPolicy();
        lru.onTouch("a");
        lru.onTouch("b");
        lru.onTouch("c");
        assertEquals("a", lru.selectVictim());
    }

    @Test
    public void touchingPromotesToMostRecent() {
        var lru = new LruEvictionPolicy();
        lru.onTouch("a");
        lru.onTouch("b");
        lru.onTouch("c");
        lru.onTouch("a");                     // a is now MRU
        assertEquals("b", lru.selectVictim());
    }

    @Test
    public void removalDropsTracking() {
        var lru = new LruEvictionPolicy();
        lru.onTouch("a");
        lru.onTouch("b");
        lru.onRemove("a");
        assertEquals("b", lru.selectVictim());
        assertEquals(1, lru.size());
    }

    @Test
    public void emptyPolicyHasNoVictim() {
        var lru = new LruEvictionPolicy();
        assertNull(lru.selectVictim());
        lru.onTouch("only");
        lru.onRemove("only");
        assertNull(lru.selectVictim());
    }
}
