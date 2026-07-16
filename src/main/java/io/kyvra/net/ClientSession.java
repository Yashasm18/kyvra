package io.kyvra.net;

import io.kyvra.command.CommandRegistry;
import io.kyvra.protocol.Reply;
import io.kyvra.protocol.RespParser;
import io.kyvra.protocol.RespWriter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Per-connection state, owned by exactly one {@link EventLoop} thread —
 * which is what lets the parser and write queue be plain unsynchronized
 * objects (the "thread-confined state" pattern used by Netty and Redis).
 *
 * <p>Read path: bytes -> {@link RespParser} -> commands -> registry ->
 * {@link Reply} -> RESP bytes queued for write. Writes are attempted
 * immediately; only if the socket back-pressures do we register
 * OP_WRITE and drain later.</p>
 */
final class ClientSession {

    private final SocketChannel channel;
    private final SelectionKey key;
    private final CommandRegistry registry;
    private final RespParser parser = new RespParser();
    private final Deque<ByteBuffer> writeQueue = new ArrayDeque<>();
    private final ByteBuffer readBuffer = ByteBuffer.allocate(16 * 1024);
    private final byte[] readScratch = new byte[16 * 1024];
    private boolean closeAfterFlush = false;

    ClientSession(SocketChannel channel, SelectionKey key, CommandRegistry registry) {
        this.channel = channel;
        this.key = key;
        this.registry = registry;
    }

    /** @return false if the connection should be closed. */
    boolean onReadable() throws IOException {
        readBuffer.clear();
        int n = channel.read(readBuffer);
        if (n < 0) return false; // peer closed
        if (n == 0) return true;

        readBuffer.flip();
        readBuffer.get(readScratch, 0, n);
        try {
            parser.feed(readScratch, n);
            List<String> command;
            while ((command = parser.next()) != null) {
                Reply reply = registry.dispatch(command);
                enqueue(RespWriter.encode(reply));
                if (!command.isEmpty() && command.get(0).equalsIgnoreCase("QUIT")) {
                    closeAfterFlush = true;
                    break;
                }
            }
        } catch (RespParser.ProtocolException e) {
            enqueue(RespWriter.encode(Reply.error(e.getMessage())));
            closeAfterFlush = true;
        }
        return flush();
    }

    boolean onWritable() throws IOException {
        return flush();
    }

    private void enqueue(byte[] bytes) {
        writeQueue.addLast(ByteBuffer.wrap(bytes));
    }

    /** @return false once the session is finished and should be closed. */
    private boolean flush() throws IOException {
        while (!writeQueue.isEmpty()) {
            ByteBuffer head = writeQueue.peekFirst();
            channel.write(head);
            if (head.hasRemaining()) {                    // kernel buffer full
                key.interestOps(SelectionKey.OP_READ | SelectionKey.OP_WRITE);
                return true;                               // resume on OP_WRITE
            }
            writeQueue.pollFirst();
        }
        key.interestOps(SelectionKey.OP_READ);
        return !closeAfterFlush;
    }
}
