package io.kyvra.command;

import io.kyvra.config.ServerConfig;
import io.kyvra.core.ShardedDataStore;
import io.kyvra.persistence.AofWriter;
import io.kyvra.server.ServerStats;

/**
 * Everything a command may need, injected as one immutable bundle.
 * {@code aof} is null when persistence is disabled or during AOF replay
 * (replayed commands must not be re-appended).
 */
public record CommandContext(
        ShardedDataStore store,
        ServerConfig config,
        ServerStats stats,
        AofWriter aof) {

    public CommandContext withoutAof() {
        return new CommandContext(store, config, stats, null);
    }
}
