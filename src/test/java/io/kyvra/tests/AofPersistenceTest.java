package io.kyvra.tests;

import io.kyvra.command.CommandContext;
import io.kyvra.command.CommandRegistry;
import io.kyvra.config.ServerConfig;
import io.kyvra.core.ShardedDataStore;
import io.kyvra.persistence.AofLoader;
import io.kyvra.persistence.AofWriter;
import io.kyvra.server.ServerStats;
import io.kyvra.testing.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static io.kyvra.testing.Assert.*;

public class AofPersistenceTest {

    private static ServerConfig config(Path dir) {
        return new ServerConfig(0, 1, 4, 0, ServerConfig.EvictionKind.NOEVICTION,
                true, dir, 10, 100);
    }

    @Test
    public void stateSurvivesRestartViaReplay() throws Exception {
        Path dir = Files.createTempDirectory("kyvra-aof-test");
        ServerConfig cfg = config(dir);
        var stats = new ServerStats();

        // --- "first process": execute mutations, journaling to the AOF
        var store1 = new ShardedDataStore(cfg, stats);
        try (var aof = new AofWriter(cfg.aofPath(), cfg.aofFsyncMillis())) {
            var registry = new CommandRegistry(new CommandContext(store1, cfg, stats, aof));
            registry.dispatch(List.of("SET", "user:1", "yashas"));
            registry.dispatch(List.of("SET", "user:2", "meghana"));
            registry.dispatch(List.of("INCR", "visits"));
            registry.dispatch(List.of("INCR", "visits"));
            registry.dispatch(List.of("DEL", "user:2"));
            registry.dispatch(List.of("APPEND", "user:1", "!"));
        } // close() drains the queue and fsyncs

        // --- "second process": fresh store, replay journal
        var store2 = new ShardedDataStore(cfg, stats);
        var replayRegistry = new CommandRegistry(new CommandContext(store2, cfg, stats, null));
        long replayed = AofLoader.replay(cfg.aofPath(), replayRegistry);

        assertEquals(6L, replayed);
        assertEquals("yashas!", store2.get("user:1"));
        assertNull(store2.get("user:2"));
        assertEquals("2", store2.get("visits"));
    }

    @Test
    public void relativeExpiryIsJournaledAsAbsoluteTime() throws Exception {
        Path dir = Files.createTempDirectory("kyvra-aof-exp");
        ServerConfig cfg = config(dir);
        var stats = new ServerStats();

        var store1 = new ShardedDataStore(cfg, stats);
        try (var aof = new AofWriter(cfg.aofPath(), cfg.aofFsyncMillis())) {
            var registry = new CommandRegistry(new CommandContext(store1, cfg, stats, aof));
            registry.dispatch(List.of("SET", "session", "abc"));
            registry.dispatch(List.of("EXPIRE", "session", "3600"));
        }

        String journal = Files.readString(cfg.aofPath());
        assertTrue(journal.contains("PEXPIREAT"),
                "EXPIRE must be rewritten to PEXPIREAT in the journal, got:\n" + journal);

        var store2 = new ShardedDataStore(cfg, stats);
        AofLoader.replay(cfg.aofPath(), new CommandRegistry(new CommandContext(store2, cfg, stats, null)));
        long ttl = store2.ttlMillis("session");
        assertTrue(ttl > 3_500_000 && ttl <= 3_600_000,
                "replayed ttl should still be ~1h, was " + ttl + "ms");
    }
}
