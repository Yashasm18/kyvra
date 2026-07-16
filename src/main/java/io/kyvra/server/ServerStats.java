package io.kyvra.server;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Lock-free runtime counters surfaced by the {@code INFO} command.
 *
 * <p>{@link LongAdder} is used for hot-path counters (commands, hits, misses)
 * because it scales far better than {@link AtomicLong} under contention from
 * multiple I/O threads: each thread bumps its own cell and the total is only
 * summed when someone actually asks for it.</p>
 */
public final class ServerStats {

    private final long startedAtMillis = System.currentTimeMillis();

    private final LongAdder commandsProcessed  = new LongAdder();
    private final LongAdder keyspaceHits       = new LongAdder();
    private final LongAdder keyspaceMisses     = new LongAdder();
    private final LongAdder expiredKeys        = new LongAdder();
    private final LongAdder evictedKeys        = new LongAdder();
    private final AtomicLong connectionsTotal  = new AtomicLong();
    private final AtomicLong connectionsActive = new AtomicLong();

    public void commandProcessed()  { commandsProcessed.increment(); }
    public void hit()               { keyspaceHits.increment(); }
    public void miss()              { keyspaceMisses.increment(); }
    public void keyExpired()        { expiredKeys.increment(); }
    public void keyEvicted()        { evictedKeys.increment(); }
    public void connectionOpened()  { connectionsTotal.incrementAndGet(); connectionsActive.incrementAndGet(); }
    public void connectionClosed()  { connectionsActive.decrementAndGet(); }

    public long uptimeSeconds()      { return (System.currentTimeMillis() - startedAtMillis) / 1000; }
    public long commands()           { return commandsProcessed.sum(); }
    public long hits()               { return keyspaceHits.sum(); }
    public long misses()             { return keyspaceMisses.sum(); }
    public long expired()            { return expiredKeys.sum(); }
    public long evicted()            { return evictedKeys.sum(); }
    public long totalConnections()   { return connectionsTotal.get(); }
    public long activeConnections()  { return connectionsActive.get(); }
}
