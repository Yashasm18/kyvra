package io.kyvra.protocol;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Incremental, non-blocking parser for client requests.
 *
 * <p>Network reads can deliver a request in arbitrary fragments (half a
 * command, three commands at once, a bulk string split across TCP segments...)
 * so this parser is written as a resumable state machine over an internal
 * growable buffer. Callers {@link #feed(byte[], int)} raw bytes as they arrive
 * and then drain fully-parsed commands with {@link #next()}.</p>
 *
 * <p>Two request encodings are supported, mirroring Redis:</p>
 * <ul>
 *   <li><b>RESP arrays of bulk strings</b> — what real clients
 *       (redis-cli, Jedis, the bundled Kyvra CLI) send:
 *       {@code *3\r\n$3\r\nSET\r\n$1\r\nk\r\n$1\r\nv\r\n}</li>
 *   <li><b>Inline commands</b> — plain text lines such as {@code SET k v},
 *       so you can poke the server with {@code nc} or {@code telnet}.</li>
 * </ul>
 */
public final class RespParser {

    /** Hard cap on a single request to protect the server from hostile input. */
    private static final int MAX_REQUEST_BYTES = 8 * 1024 * 1024;

    private byte[] buf = new byte[4096];
    private int writePos = 0;   // where the next fed byte lands
    private int readPos  = 0;   // where parsing resumes

    /** Thrown on malformed input; the connection should be closed. */
    public static final class ProtocolException extends RuntimeException {
        public ProtocolException(String message) { super(message); }
    }

    /** Appends {@code len} bytes from {@code data} to the internal buffer. */
    public void feed(byte[] data, int len) {
        if (writePos + len > MAX_REQUEST_BYTES) {
            throw new ProtocolException("ERR request exceeds maximum allowed size");
        }
        ensureCapacity(writePos + len);
        System.arraycopy(data, 0, buf, writePos, len);
        writePos += len;
    }

    /**
     * Attempts to parse the next complete command.
     *
     * @return the command as a list of argument strings, or {@code null} if
     *         more bytes are required.
     */
    public List<String> next() {
        while (true) {
            if (readPos >= writePos) { compact(); return null; }

            int mark = readPos;
            List<String> cmd = (buf[readPos] == '*') ? tryParseArray() : tryParseInline();
            if (cmd == null) {           // incomplete — rewind and wait for more bytes
                readPos = mark;
                compact();
                return null;
            }
            if (cmd.isEmpty()) continue; // blank inline line — skip it
            compact();
            return cmd;
        }
    }

    // ------------------------------------------------------------------ RESP

    private List<String> tryParseArray() {
        readPos++; // consume '*'
        Long count = tryReadIntegerLine();
        if (count == null) return null;
        if (count < 0 || count > 1024) throw new ProtocolException("ERR invalid multibulk length");

        List<String> args = new ArrayList<>(count.intValue());
        for (int i = 0; i < count; i++) {
            if (readPos >= writePos) return null;
            if (buf[readPos] != '$') throw new ProtocolException("ERR expected bulk string ('$')");
            readPos++;
            Long len = tryReadIntegerLine();
            if (len == null) return null;
            if (len < 0 || len > MAX_REQUEST_BYTES) throw new ProtocolException("ERR invalid bulk length");
            if (writePos - readPos < len + 2) return null; // payload + CRLF not here yet
            args.add(new String(buf, readPos, len.intValue(), StandardCharsets.UTF_8));
            readPos += len.intValue();
            if (buf[readPos] != '\r' || buf[readPos + 1] != '\n') {
                throw new ProtocolException("ERR bulk string not terminated by CRLF");
            }
            readPos += 2;
        }
        return args;
    }

    /** Reads digits terminated by CRLF; null if the line is incomplete. */
    private Long tryReadIntegerLine() {
        long value = 0;
        boolean any = false;
        int i = readPos;
        while (i < writePos) {
            byte b = buf[i];
            if (b == '\r') {
                if (i + 1 >= writePos) return null;
                if (buf[i + 1] != '\n') throw new ProtocolException("ERR expected LF after CR");
                if (!any) throw new ProtocolException("ERR malformed length");
                readPos = i + 2;
                return value;
            }
            if (b < '0' || b > '9') throw new ProtocolException("ERR malformed length");
            value = value * 10 + (b - '0');
            any = true;
            i++;
        }
        return null;
    }

    // ---------------------------------------------------------------- inline

    private List<String> tryParseInline() {
        int i = readPos;
        while (i < writePos) {
            if (buf[i] == '\n') {
                int end = (i > readPos && buf[i - 1] == '\r') ? i - 1 : i;
                String line = new String(buf, readPos, end - readPos, StandardCharsets.UTF_8);
                readPos = i + 1;
                List<String> args = new ArrayList<>();
                for (String token : line.trim().split("\\s+")) {
                    if (!token.isEmpty()) args.add(token);
                }
                return args;
            }
            i++;
        }
        return null; // no full line yet
    }

    // --------------------------------------------------------------- plumbing

    private void ensureCapacity(int needed) {
        if (needed <= buf.length) return;
        int newSize = Math.max(buf.length * 2, needed);
        buf = Arrays.copyOf(buf, newSize);
    }

    /** Discards consumed bytes so the buffer does not grow without bound. */
    private void compact() {
        if (readPos == 0) return;
        int remaining = writePos - readPos;
        System.arraycopy(buf, readPos, buf, 0, remaining);
        writePos = remaining;
        readPos = 0;
    }
}
