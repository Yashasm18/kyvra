package io.kyvra.tests;

import io.kyvra.config.ServerConfig;
import io.kyvra.core.ShardedDataStore;
import io.kyvra.core.ValueEntry;
import io.kyvra.server.ServerStats;
import io.kyvra.testing.Test;

import static io.kyvra.testing.Assert.*;

public class DataStoreTest {

    private static ShardedDataStore store(long maxMemory, ServerConfig.EvictionKind eviction) {
        var cfg = new ServerConfig(0, 1, 4, maxMemory, eviction, false,
                java.nio.file.Path.of("data"), 50, 100);
        return new ShardedDataStore(cfg, new ServerStats());
    }

    @Test
    public void setGetDeleteRoundTrip() {
        var store = store(0, ServerConfig.EvictionKind.NOEVICTION);
        store.set("k", "v", ValueEntry.NO_EXPIRY);
        assertEquals("v", store.get("k"));
        assertTrue(store.delete("k"), "delete should report the key existed");
        assertNull(store.get("k"));
        assertFalse(store.delete("k"), "second delete should be a no-op");
    }

    @Test
    public void expiredKeysAreReapedLazily() throws Exception {
        var store = store(0, ServerConfig.EvictionKind.NOEVICTION);
        store.set("temp", "v", System.currentTimeMillis() + 30);
        assertEquals("v", store.get("temp"));
        Thread.sleep(60);
        assertNull(store.get("temp"));      // lazy reap on read
        assertEquals(0L, store.size());
    }

    @Test
    public void activeSweepReapsWithoutReads() throws Exception {
        var store = store(0, ServerConfig.EvictionKind.NOEVICTION);
        for (int i = 0; i < 50; i++) {
            store.set("t:" + i, "v", System.currentTimeMillis() + 20);
        }
        Thread.sleep(50);
        int reaped = 0;
        for (int pass = 0; pass < 10; pass++) reaped += store.sweepExpired(25);
        assertEquals(50, reaped);
        assertEquals(0L, store.size());
    }

    @Test
    public void incrByIsNumericallyStrict() {
        var store = store(0, ServerConfig.EvictionKind.NOEVICTION);
        assertEquals(1L, store.incrBy("counter", 1));
        assertEquals(11L, store.incrBy("counter", 10));
        assertEquals(6L, store.incrBy("counter", -5));
        store.set("text", "not-a-number", ValueEntry.NO_EXPIRY);
        try {
            store.incrBy("text", 1);
            throw new AssertionError("expected NumberFormatException");
        } catch (NumberFormatException expected) { /* ok */ }
    }

    @Test
    public void ttlSemanticsMatchRedis() {
        var store = store(0, ServerConfig.EvictionKind.NOEVICTION);
        assertEquals(-2L, store.ttlMillis("missing"));
        store.set("k", "v", ValueEntry.NO_EXPIRY);
        assertEquals(-1L, store.ttlMillis("k"));
        store.expireAt("k", System.currentTimeMillis() + 5000);
        long ttl = store.ttlMillis("k");
        assertTrue(ttl > 4000 && ttl <= 5000, "ttl should be ~5000ms, was " + ttl);
        store.persist("k");
        assertEquals(-1L, store.ttlMillis("k"));
    }

    @Test
    public void lruEvictsUnderMemoryPressureAndKeepsHotKeys() {
        // Tiny budget; single value ~ 96 + key + value chars * 2 bytes.
        var store = store(4 * 1024, ServerConfig.EvictionKind.LRU);
        String filler = "x".repeat(100);
        for (int i = 0; i < 200; i++) {
            store.set("key:" + i, filler, ValueEntry.NO_EXPIRY);
            store.get("key:0"); // keep key:0 hot the whole time
        }
        assertTrue(store.size() < 200, "store must have evicted under pressure");
        assertEquals(filler, store.get("key:0")); // hot key survived
    }

    @Test
    public void noevictionRejectsWritesWhenFull() {
        var store = store(1 * 1024, ServerConfig.EvictionKind.NOEVICTION);
        String filler = "x".repeat(100);
        boolean sawRejection = false;
        for (int i = 0; i < 50; i++) {
            if (!store.set("key:" + i, filler, ValueEntry.NO_EXPIRY)) {
                sawRejection = true;
                break;
            }
        }
        assertTrue(sawRejection, "noeviction must reject writes once over budget");
    }

    @Test
    public void appendAndKeysWork() {
        var store = store(0, ServerConfig.EvictionKind.NOEVICTION);
        assertEquals(5L, store.append("greet", "hello"));
        assertEquals(11L, store.append("greet", " world"));
        assertEquals("hello world", store.get("greet"));
        store.set("other", "1", ValueEntry.NO_EXPIRY);
        assertEquals(2, store.keys().size());
    }
}
