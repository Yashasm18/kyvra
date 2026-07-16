package io.kyvra.cli;

import io.kyvra.protocol.Reply;
import io.kyvra.protocol.RespParser;
import io.kyvra.protocol.RespWriter;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

/**
 * Interactive REPL client, in the spirit of redis-cli.
 * Usage: java io.kyvra.cli.KyvraCli [host] [port]
 */
public final class KyvraCli {

    public static void main(String[] args) throws IOException {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 6380;

        try (Socket socket = new Socket(host, port);
             Scanner scanner = new Scanner(System.in)) {
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            System.out.println("connected to kyvra at " + host + ":" + port
                    + " (type 'quit' to exit)");

            while (true) {
                System.out.print(host + ":" + port + "> ");
                if (!scanner.hasNextLine()) break;
                List<String> tokens = tokenize(scanner.nextLine());
                if (tokens.isEmpty()) continue;

                out.write(RespWriter.encodeCommand(tokens));
                out.flush();
                System.out.println(render(readReply(in)));
                if (tokens.get(0).equalsIgnoreCase("quit")) break;
            }
        }
    }

    /** Splits on whitespace but respects "double quoted" strings. */
    static List<String> tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (char c : line.toCharArray()) {
            if (c == '"') { inQuotes = !inQuotes; continue; }
            if (!inQuotes && Character.isWhitespace(c)) {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) tokens.add(current.toString());
        return tokens;
    }

    /** Blocking read of one full RESP reply from the stream. */
    static String readReply(InputStream in) throws IOException {
        // Reuse the server's incremental parser trick in reverse: accumulate
        // bytes until a full reply parses. Replies are parsed structurally here.
        StringBuilder raw = new StringBuilder();
        byte[] chunk = new byte[8192];
        RespReplyDecoder decoder = new RespReplyDecoder();
        while (true) {
            int n = in.read(chunk);
            if (n < 0) throw new IOException("server closed connection");
            String rendered = decoder.feed(chunk, n);
            if (rendered != null) return rendered;
            raw.append(new String(chunk, 0, n));
        }
    }

    static String render(String s) { return s; }

    /** Minimal incremental decoder for RESP replies (the server->client direction). */
    static final class RespReplyDecoder {
        private byte[] buf = new byte[8192];
        private int len = 0;

        String feed(byte[] chunk, int n) {
            if (len + n > buf.length) {
                byte[] bigger = new byte[Math.max(buf.length * 2, len + n)];
                System.arraycopy(buf, 0, bigger, 0, len);
                buf = bigger;
            }
            System.arraycopy(chunk, 0, buf, len, n);
            len += n;
            int[] pos = {0};
            String result = tryDecode(pos, 0);
            return (result == null) ? null : result;
        }

        private String tryDecode(int[] pos, int depth) {
            if (pos[0] >= len) return null;
            char type = (char) buf[pos[0]++];
            String line = readLine(pos);
            if (line == null) return null;
            switch (type) {
                case '+': return line;
                case '-': return "(error) " + line;
                case ':': return "(integer) " + line;
                case '$': {
                    int size = Integer.parseInt(line);
                    if (size == -1) return "(nil)";
                    if (len - pos[0] < size + 2) return null;
                    String value = new String(buf, pos[0], size);
                    pos[0] += size + 2;
                    return depth == 0 ? "\"" + value + "\"" : value;
                }
                case '*': {
                    int count = Integer.parseInt(line);
                    if (count == 0) return "(empty array)";
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < count; i++) {
                        String item = tryDecode(pos, depth + 1);
                        if (item == null) return null;
                        sb.append(i + 1).append(") \"").append(item).append('"');
                        if (i < count - 1) sb.append('\n');
                    }
                    return sb.toString();
                }
                default: return "(unknown reply type '" + type + "')";
            }
        }

        private String readLine(int[] pos) {
            for (int i = pos[0]; i + 1 < len; i++) {
                if (buf[i] == '\r' && buf[i + 1] == '\n') {
                    String line = new String(buf, pos[0], i - pos[0]);
                    pos[0] = i + 2;
                    return line;
                }
            }
            return null;
        }
    }
}
