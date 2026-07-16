package io.kyvra;

import io.kyvra.command.CommandContext;
import io.kyvra.command.CommandRegistry;
import io.kyvra.config.ServerConfig;
import io.kyvra.core.ExpiryManager;
import io.kyvra.core.ShardedDataStore;
import io.kyvra.net.NioServer;
import io.kyvra.persistence.AofLoader;
import io.kyvra.persistence.AofWriter;
import io.kyvra.server.ServerStats;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;

/**
 * Kyvra — an in-memory key-value store speaking the Redis protocol,
 * written in pure Java with zero dependencies.
 *
 * <p>Composition root: wires config -> store -> persistence -> commands ->
 * networking, replays the journal, then serves until SIGTERM.</p>
 */
public final class KyvraServer implements AutoCloseable {

    private final ServerConfig config;
    private final NioServer nioServer;
    private final ExpiryManager expiryManager;
    private final AofWriter aofWriter;

    public KyvraServer(ServerConfig config) throws IOException {
        this.config = config;
        ServerStats stats = new ServerStats();
        ShardedDataStore store = new ShardedDataStore(config, stats);

        // 1. Replay the journal through the normal pipeline (no re-journaling).
        AofWriter aof = null;
        if (config.aofEnabled()) {
            var replayCtx = new CommandContext(store, config, stats, null);
            long replayed = AofLoader.replay(config.aofPath(), new CommandRegistry(replayCtx));
            if (replayed > 0) {
                log("replayed " + replayed + " commands from " + config.aofPath());
            }
            aof = new AofWriter(config.aofPath(), config.aofFsyncMillis());
        }
        this.aofWriter = aof;

        // 2. Live pipeline.
        var ctx = new CommandContext(store, config, stats, aofWriter);
        var registry = new CommandRegistry(ctx);
        this.expiryManager = new ExpiryManager(store, config.expirySweepMillis());
        this.nioServer = new NioServer(config, registry, stats);
    }

    public int port() throws IOException {
        return nioServer.boundPort();
    }

    @Override
    public void close() {
        nioServer.close();
        expiryManager.close();
        if (aofWriter != null) aofWriter.close(); // final flush + fsync
    }

    private static void log(String message) {
        System.out.println("[kyvra] " + message);
    }

    public static void main(String[] args) throws Exception {
        ServerConfig config = ServerConfig.fromArgs(args);
        KyvraServer server = new KyvraServer(config);
        log("kyvra " + ServerConfig.VERSION + " listening on port " + server.port()
                + " | io-threads=" + config.ioThreads()
                + " shards=" + config.shards()
                + " eviction=" + config.eviction()
                + " aof=" + config.aofEnabled());

        CountDownLatch shutdown = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log("shutting down...");
            server.close();
            shutdown.countDown();
        }, "kyvra-shutdown"));
        shutdown.await();
    }
}
