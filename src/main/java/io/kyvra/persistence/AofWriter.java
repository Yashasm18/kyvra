package io.kyvra.persistence;

import io.kyvra.protocol.RespWriter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Append-only-file journal with group commit.
 *
 * <p>Command threads never touch the disk: they drop the already-encoded
 * RESP bytes of each successful mutation onto a queue and move on. A single
 * background writer drains the queue in batches and issues one
 * {@code fsync} per batch (bounded by {@code fsyncMillis}), amortizing the
 * most expensive syscall in any write path across many commands — the same
 * trade Redis makes with {@code appendfsync everysec}.</p>
 */
public final class AofWriter implements AutoCloseable {

    private static final byte[] POISON = new byte[0];

    private final FileChannel channel;
    private final BlockingQueue<byte[]> queue = new LinkedBlockingQueue<>(100_000);
    private final Thread writerThread;
    private final long fsyncMillis;
    private volatile boolean closed = false;

    public AofWriter(Path path, long fsyncMillis) throws IOException {
        Files.createDirectories(path.getParent() == null ? Path.of(".") : path.getParent());
        this.channel = FileChannel.open(path,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        this.fsyncMillis = fsyncMillis;
        this.writerThread = new Thread(this::drainLoop, "kyvra-aof");
        this.writerThread.start();
    }

    /** Journals one mutating command. Non-blocking unless the queue is full. */
    public void append(List<String> commandArgs) {
        if (closed) return;
        try {
            queue.put(RespWriter.encodeCommand(commandArgs));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void drainLoop() {
        List<byte[]> batch = new ArrayList<>(1024);
        while (true) {
            try {
                byte[] first = queue.poll(fsyncMillis, TimeUnit.MILLISECONDS);
                if (first == null) continue;
                if (first == POISON) return;

                batch.clear();
                batch.add(first);
                queue.drainTo(batch, 4096);

                boolean poisoned = batch.remove(POISON);
                writeBatch(batch);
                if (poisoned) return;
            } catch (InterruptedException e) {
                return;
            } catch (IOException e) {
                System.err.println("[kyvra-aof] write failed: " + e);
            }
        }
    }

    private void writeBatch(List<byte[]> batch) throws IOException {
        int total = 0;
        for (byte[] b : batch) total += b.length;
        ByteBuffer buffer = ByteBuffer.allocate(total);
        for (byte[] b : batch) buffer.put(b);
        buffer.flip();
        while (buffer.hasRemaining()) channel.write(buffer);
        channel.force(false); // one fsync for the whole batch
    }

    /** Flushes everything queued so far and stops the writer. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        queue.add(POISON);
        try {
            writerThread.join(5000);
            channel.close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {}
    }
}
