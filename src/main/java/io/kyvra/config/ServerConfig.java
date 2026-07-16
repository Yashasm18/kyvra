package io.kyvra.config;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Immutable server configuration, populated from {@code --key=value} CLI
 * arguments. A record keeps this boilerplate-free while remaining explicit.
 *
 * <pre>
 * java -cp out io.kyvra.KyvraServer \
 *     --port=6380 --io-threads=2 --shards=16 \
 *     --max-memory=64mb --eviction=lru \
 *     --aof=true --data-dir=./data --aof-fsync-ms=50
 * </pre>
 */
public record ServerConfig(
        int port,
        int ioThreads,
        int shards,
        long maxMemoryBytes,      // 0 = unlimited
        EvictionKind eviction,
        boolean aofEnabled,
        Path dataDir,
        long aofFsyncMillis,
        long expirySweepMillis) {

    public enum EvictionKind { NOEVICTION, LRU }

    public static final String VERSION = "1.0.0";

    public static ServerConfig defaults() {
        return new ServerConfig(
                6380,
                Math.max(2, Runtime.getRuntime().availableProcessors() / 2),
                16,
                0,
                EvictionKind.NOEVICTION,
                true,
                Path.of("data"),
                50,
                100);
    }

    public static ServerConfig fromArgs(String[] args) {
        var cfg = defaults();
        int port = cfg.port();
        int ioThreads = cfg.ioThreads();
        int shards = cfg.shards();
        long maxMemory = cfg.maxMemoryBytes();
        EvictionKind eviction = cfg.eviction();
        boolean aof = cfg.aofEnabled();
        Path dataDir = cfg.dataDir();
        long fsyncMs = cfg.aofFsyncMillis();
        long sweepMs = cfg.expirySweepMillis();

        for (String arg : args) {
            if (!arg.startsWith("--") || !arg.contains("=")) {
                throw new IllegalArgumentException("Unrecognized argument: " + arg
                        + " (expected --key=value)");
            }
            String key = arg.substring(2, arg.indexOf('='));
            String value = arg.substring(arg.indexOf('=') + 1);
            switch (key) {
                case "port"            -> port = Integer.parseInt(value);
                case "io-threads"      -> ioThreads = Integer.parseInt(value);
                case "shards"          -> shards = Integer.parseInt(value);
                case "max-memory"      -> maxMemory = parseBytes(value);
                case "eviction"        -> eviction = EvictionKind.valueOf(value.toUpperCase(Locale.ROOT));
                case "aof"             -> aof = Boolean.parseBoolean(value);
                case "data-dir"        -> dataDir = Path.of(value);
                case "aof-fsync-ms"    -> fsyncMs = Long.parseLong(value);
                case "expiry-sweep-ms" -> sweepMs = Long.parseLong(value);
                default -> throw new IllegalArgumentException("Unknown option: --" + key);
            }
        }
        if (Integer.bitCount(shards) != 1) {
            throw new IllegalArgumentException("--shards must be a power of two, got " + shards);
        }
        return new ServerConfig(port, ioThreads, shards, maxMemory, eviction,
                aof, dataDir, fsyncMs, sweepMs);
    }

    /** Parses human-friendly sizes: {@code 1048576}, {@code 512kb}, {@code 64mb}, {@code 2gb}. */
    static long parseBytes(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        long multiplier = 1;
        if (s.endsWith("kb"))      { multiplier = 1L << 10; s = s.substring(0, s.length() - 2); }
        else if (s.endsWith("mb")) { multiplier = 1L << 20; s = s.substring(0, s.length() - 2); }
        else if (s.endsWith("gb")) { multiplier = 1L << 30; s = s.substring(0, s.length() - 2); }
        return Long.parseLong(s.trim()) * multiplier;
    }

    public Path aofPath() {
        return dataDir.resolve("kyvra.aof");
    }
}
