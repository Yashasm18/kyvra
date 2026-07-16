package io.kyvra.tests;

import io.kyvra.KyvraServer;
import io.kyvra.config.ServerConfig;
import io.kyvra.testing.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static io.kyvra.testing.Assert.*;

/** End-to-end: boots the real server on an ephemeral port, talks raw RESP over TCP. */
public class IntegrationTest {

    private static ServerConfig testConfig() throws IOException {
        return new ServerConfig(0 /* ephemeral port */, 2, 8, 0,
                ServerConfig.EvictionKind.NOEVICTION, false,
                Files.createTempDirectory("kyvra-it"), 50, 100);
    }

    private static String roundTrip(Socket socket, String wire) throws IOException {
        OutputStream out = socket.getOutputStream();
        out.write(wire.getBytes(StandardCharsets.UTF_8));
        out.flush();
        InputStream in = socket.getInputStream();
        byte[] buf = new byte[8192];
        int n = in.read(buf);
        return new String(buf, 0, n, StandardCharsets.UTF_8);
    }

    @Test
    public void fullSessionOverRealSocket() throws Exception {
        try (KyvraServer server = new KyvraServer(testConfig())) {
            try (Socket socket = new Socket("127.0.0.1", server.port())) {
                socket.setTcpNoDelay(true);
                assertEquals("+PONG\r\n",
                        roundTrip(socket, "*1\r\n$4\r\nPING\r\n"));
                assertEquals("+OK\r\n",
                        roundTrip(socket, "*3\r\n$3\r\nSET\r\n$4\r\nname\r\n$6\r\nkyvra!\r\n"));
                assertEquals("$6\r\nkyvra!\r\n",
                        roundTrip(socket, "*2\r\n$3\r\nGET\r\n$4\r\nname\r\n"));
                assertEquals("$-1\r\n",
                        roundTrip(socket, "*2\r\n$3\r\nGET\r\n$7\r\nmissing\r\n"));
                assertEquals(":1\r\n",
                        roundTrip(socket, "*2\r\n$3\r\nDEL\r\n$4\r\nname\r\n"));
            }
        }
    }

    @Test
    public void inlineCommandsWorkLikeTelnet() throws Exception {
        try (KyvraServer server = new KyvraServer(testConfig())) {
            try (Socket socket = new Socket("127.0.0.1", server.port())) {
                assertEquals("+OK\r\n",   roundTrip(socket, "SET lang java\r\n"));
                assertEquals("$4\r\njava\r\n", roundTrip(socket, "GET lang\r\n"));
            }
        }
    }

    @Test
    public void concurrentClientsIncrementAtomically() throws Exception {
        try (KyvraServer server = new KyvraServer(testConfig())) {
            int threads = 8, incrementsEach = 500;
            Thread[] workers = new Thread[threads];
            for (int t = 0; t < threads; t++) {
                workers[t] = new Thread(() -> {
                    try (Socket socket = new Socket("127.0.0.1", server.port())) {
                        socket.setTcpNoDelay(true);
                        for (int i = 0; i < incrementsEach; i++) {
                            roundTrip(socket, "*2\r\n$4\r\nINCR\r\n$3\r\nctr\r\n");
                        }
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
                workers[t].start();
            }
            for (Thread w : workers) w.join();

            try (Socket socket = new Socket("127.0.0.1", server.port())) {
                String reply = roundTrip(socket, "*2\r\n$3\r\nGET\r\n$3\r\nctr\r\n");
                assertEquals("$4\r\n" + (threads * incrementsEach) + "\r\n", reply);
            }
        }
    }
}
