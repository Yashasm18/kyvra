package io.kyvra.net;

import io.kyvra.command.CommandRegistry;
import io.kyvra.server.ServerStats;

import java.io.IOException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.Iterator;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * One selector + one thread servicing many connections — the reactor
 * pattern. The acceptor hands new sockets over via a lock-free queue and a
 * {@link Selector#wakeup()}, after which the connection lives on this thread
 * for its whole life.
 */
final class EventLoop implements Runnable {

    private final Selector selector;
    private final CommandRegistry registry;
    private final ServerStats stats;
    private final Queue<SocketChannel> pendingRegistrations = new ConcurrentLinkedQueue<>();
    private volatile boolean running = true;

    EventLoop(CommandRegistry registry, ServerStats stats) throws IOException {
        this.selector = Selector.open();
        this.registry = registry;
        this.stats = stats;
    }

    /** Called from the acceptor thread. */
    void adopt(SocketChannel channel) {
        pendingRegistrations.add(channel);
        selector.wakeup();
    }

    void shutdown() {
        running = false;
        selector.wakeup();
    }

    @Override
    public void run() {
        while (running) {
            try {
                selector.select();
                registerPending();
                Iterator<SelectionKey> it = selector.selectedKeys().iterator();
                while (it.hasNext()) {
                    SelectionKey key = it.next();
                    it.remove();
                    if (!key.isValid()) continue;
                    ClientSession session = (ClientSession) key.attachment();
                    boolean alive = true;
                    try {
                        if (key.isReadable())            alive = session.onReadable();
                        if (alive && key.isWritable())   alive = session.onWritable();
                    } catch (IOException e) {
                        alive = false;
                    }
                    if (!alive) close(key);
                }
            } catch (IOException e) {
                if (running) System.err.println("[kyvra-io] selector error: " + e);
            }
        }
        closeAll();
    }

    private void registerPending() throws IOException {
        SocketChannel channel;
        while ((channel = pendingRegistrations.poll()) != null) {
            channel.configureBlocking(false);
            channel.socket().setTcpNoDelay(true);
            SelectionKey key = channel.register(selector, SelectionKey.OP_READ);
            key.attach(new ClientSession(channel, key, registry));
            stats.connectionOpened();
        }
    }

    private void close(SelectionKey key) {
        stats.connectionClosed();
        key.cancel();
        try { key.channel().close(); } catch (IOException ignored) {}
    }

    private void closeAll() {
        for (SelectionKey key : selector.keys()) {
            try { key.channel().close(); } catch (IOException ignored) {}
        }
        try { selector.close(); } catch (IOException ignored) {}
    }
}
