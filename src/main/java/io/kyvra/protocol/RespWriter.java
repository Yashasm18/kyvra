package io.kyvra.protocol;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Serializes {@link Reply} values (and outbound requests) into RESP bytes.
 * The exhaustive {@code switch} over the sealed hierarchy means adding a new
 * reply type without handling it here is a compile-time error.
 */
public final class RespWriter {

    private static final byte[] CRLF     = {'\r', '\n'};
    private static final byte[] NIL_BULK = "$-1\r\n".getBytes(StandardCharsets.UTF_8);

    private RespWriter() {}

    public static byte[] encode(Reply reply) {
        var out = new ByteArrayOutputStream(64);
        write(reply, out);
        return out.toByteArray();
    }

    private static void write(Reply reply, ByteArrayOutputStream out) {
        switch (reply) {
            case Reply.SimpleString s -> { out.write('+'); raw(s.value(), out); crlf(out); }
            case Reply.Err e          -> { out.write('-'); raw(e.message(), out); crlf(out); }
            case Reply.Int i          -> { out.write(':'); raw(Long.toString(i.value()), out); crlf(out); }
            case Reply.Nil ignored    -> out.writeBytes(NIL_BULK);
            case Reply.Bulk b         -> bulk(b.value(), out);
            case Reply.Multi m        -> {
                out.write('*');
                raw(Integer.toString(m.items().size()), out);
                crlf(out);
                for (Reply item : m.items()) write(item, out);
            }
        }
    }

    /** Encodes a client request as a RESP array of bulk strings. */
    public static byte[] encodeCommand(List<String> args) {
        var out = new ByteArrayOutputStream(64);
        out.write('*');
        raw(Integer.toString(args.size()), out);
        crlf(out);
        for (String arg : args) bulk(arg, out);
        return out.toByteArray();
    }

    private static void bulk(String value, ByteArrayOutputStream out) {
        byte[] payload = value.getBytes(StandardCharsets.UTF_8);
        out.write('$');
        raw(Integer.toString(payload.length), out);
        crlf(out);
        out.writeBytes(payload);
        crlf(out);
    }

    private static void raw(String s, ByteArrayOutputStream out) {
        out.writeBytes(s.getBytes(StandardCharsets.UTF_8));
    }

    private static void crlf(ByteArrayOutputStream out) {
        out.writeBytes(CRLF);
    }
}
