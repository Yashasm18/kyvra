package io.kyvra.core;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Active TTL reaper. Expiry in Kyvra is two-pronged, like Redis:
 * lazy (a lookup that finds a dead entry reaps it) plus this background
 * sweeper, which visits a bounded sample of each shard on a fixed cadence so
 * keys that are never read again still get reclaimed. Bounding the sample
 * keeps each sweep's lock hold time small and predictable.
 */
public final class ExpiryManager implements AutoCloseable {

    private static final int PER_SHARD_SAMPLE = 25;

    private final ShardedDataStore store;
    private final ScheduledExecutorService scheduler;

    public ExpiryManager(ShardedDataStore store, long sweepIntervalMillis) {
        this.store = store;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "kyvra-expiry");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::sweep,
                sweepIntervalMillis, sweepIntervalMillis, TimeUnit.MILLISECONDS);
    }

    private void sweep() {
        try {
            store.sweepExpired(PER_SHARD_SAMPLE);
        } catch (Throwable t) {
            System.err.println("[kyvra-expiry] sweep failed: " + t);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
