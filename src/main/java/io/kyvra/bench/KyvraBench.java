package io.kyvra.bench;

import io.kyvra.protocol.RespWriter;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Load generator: N client threads issuing synchronous SET/GET pairs,
 * reporting throughput and latency percentiles.
 *
 * Usage: java io.kyvra.bench.KyvraBench [host] [port] [clients] [requestsPerClient] [valueBytes]
 */
public final class KyvraBench {

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 6380;
        int clients = args.length > 2 ? Integer.parseInt(args[2]) : 8;
        int requests = args.length > 3 ? Integer.parseInt(args[3]) : 10_000;
        int valueBytes = args.length > 4 ? Integer.parseInt(args[4]) : 64;

        String value = "x".repeat(valueBytes);
        long[][] latencies = new long[clients][requests];
        AtomicLong errors = new AtomicLong();
        CountDownLatch done = new CountDownLatch(clients);

        System.out.printf("kyvra-bench: %d clients x %d requests, %dB values -> %s:%d%n",
                clients, requests, valueBytes, host, port);
        long start = System.nanoTime();

        for (int c = 0; c < clients; c++) {
            final int clientId = c;
            new Thread(() -> {
                try (Socket socket = new Socket(host, port)) {
                    socket.setTcpNoDelay(true);
                    OutputStream out = socket.getOutputStream();
                    InputStream in = socket.getInputStream();
                    byte[] readBuf = new byte[8192];
                    for (int i = 0; i < requests; i++) {
                        String key = "bench:" + clientId + ":" + i;
                        long t0 = System.nanoTime();
                        roundTrip(out, in, readBuf, List.of("SET", key, value));
                        roundTrip(out, in, readBuf, List.of("GET", key));
                        latencies[clientId][i] = System.nanoTime() - t0;
                    }
                } catch (IOException e) {
                    errors.incrementAndGet();
                } finally {
                    done.countDown();
                }
            }, "bench-" + c).start();
        }

        done.await();
        double seconds = (System.nanoTime() - start) / 1e9;
        long totalOps = 2L * clients * requests; // SET + GET per iteration

        long[] flat = Arrays.stream(latencies).flatMapToLong(Arrays::stream).sorted().toArray();
        System.out.printf("completed %,d ops in %.2fs -> %,.0f ops/sec (errors: %d)%n",
                totalOps, seconds, totalOps / seconds, errors.get());
        System.out.printf("latency per SET+GET pair: p50=%.2fms p95=%.2fms p99=%.2fms max=%.2fms%n",
                ms(flat, 0.50), ms(flat, 0.95), ms(flat, 0.99), flat[flat.length - 1] / 1e6);
    }

    private static void roundTrip(OutputStream out, InputStream in, byte[] readBuf,
                                  List<String> command) throws IOException {
        out.write(RespWriter.encodeCommand(command));
        out.flush();
        // Replies here are single-line or single-bulk; one read suffices on loopback,
        // but loop until the terminating CRLF to stay correct.
        int total = 0;
        while (true) {
            int n = in.read(readBuf, total, readBuf.length - total);
            if (n < 0) throw new IOException("connection closed");
            total += n;
            if (total >= 2 && readBuf[total - 2] == '\r' && readBuf[total - 1] == '\n') return;
        }
    }

    private static double ms(long[] sorted, double percentile) {
        return sorted[(int) (sorted.length * percentile)] / 1e6;
    }
}
