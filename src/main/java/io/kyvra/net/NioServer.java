package io.kyvra.net;

import io.kyvra.command.CommandRegistry;
import io.kyvra.config.ServerConfig;
import io.kyvra.server.ServerStats;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;

/**
 * Boss/worker NIO server: a single blocking acceptor thread distributes new
 * connections round-robin across N {@link EventLoop} workers. Total threads
 * are fixed and tiny regardless of connection count — the reason eventloop
 * servers handle tens of thousands of sockets where thread-per-connection
 * designs fall over.
 */
public final class NioServer implements AutoCloseable {

    private final ServerSocketChannel serverChannel;
    private final EventLoop[] loops;
    private final Thread[] loopThreads;
    private final Thread acceptorThread;
    private volatile boolean running = true;
    private long nextLoop = 0;

    public NioServer(ServerConfig cfg, CommandRegistry registry, ServerStats stats) throws IOException {
        this.serverChannel = ServerSocketChannel.open();
        serverChannel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
        serverChannel.bind(new InetSocketAddress(cfg.port()));

        this.loops = new EventLoop[cfg.ioThreads()];
        this.loopThreads = new Thread[cfg.ioThreads()];
        for (int i = 0; i < loops.length; i++) {
            loops[i] = new EventLoop(registry, stats);
            loopThreads[i] = new Thread(loops[i], "kyvra-io-" + i);
            loopThreads[i].start();
        }
        this.acceptorThread = new Thread(this::acceptLoop, "kyvra-acceptor");
        this.acceptorThread.start();
    }

    /** The port actually bound (useful when configured with port 0 in tests). */
    public int boundPort() throws IOException {
        return ((InetSocketAddress) serverChannel.getLocalAddress()).getPort();
    }

    private void acceptLoop() {
        while (running) {
            try {
                SocketChannel client = serverChannel.accept(); // blocking
                loops[(int) (nextLoop++ % loops.length)].adopt(client);
            } catch (IOException e) {
                if (running) System.err.println("[kyvra-acceptor] " + e);
            }
        }
    }

    @Override
    public void close() {
        running = false;
        try { serverChannel.close(); } catch (IOException ignored) {}
        for (EventLoop loop : loops) loop.shutdown();
        try {
            acceptorThread.join(1000);
            for (Thread t : loopThreads) t.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
