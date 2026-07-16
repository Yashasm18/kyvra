package io.kyvra.tests;

import io.kyvra.protocol.RespParser;
import io.kyvra.testing.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static io.kyvra.testing.Assert.*;

public class RespParserTest {

    private static void feed(RespParser p, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        p.feed(b, b.length);
    }

    @Test
    public void parsesCompleteArrayCommand() {
        var p = new RespParser();
        feed(p, "*3\r\n$3\r\nSET\r\n$1\r\nk\r\n$5\r\nhello\r\n");
        assertEquals(List.of("SET", "k", "hello"), p.next());
        assertNull(p.next());
    }

    @Test
    public void resumesAcrossPartialReads() {
        var p = new RespParser();
        String wire = "*2\r\n$3\r\nGET\r\n$3\r\nfoo\r\n";
        // deliver one byte at a time — worst-case fragmentation
        for (int i = 0; i < wire.length() - 1; i++) {
            feed(p, String.valueOf(wire.charAt(i)));
            assertNull(p.next());
        }
        feed(p, String.valueOf(wire.charAt(wire.length() - 1)));
        assertEquals(List.of("GET", "foo"), p.next());
    }

    @Test
    public void parsesMultiplePipelinedCommands() {
        var p = new RespParser();
        feed(p, "*1\r\n$4\r\nPING\r\n*1\r\n$4\r\nPING\r\n");
        assertEquals(List.of("PING"), p.next());
        assertEquals(List.of("PING"), p.next());
        assertNull(p.next());
    }

    @Test
    public void parsesInlineCommands() {
        var p = new RespParser();
        feed(p, "SET greeting  hello\r\nGET greeting\n");
        assertEquals(List.of("SET", "greeting", "hello"), p.next());
        assertEquals(List.of("GET", "greeting"), p.next());
    }

    @Test
    public void bulkStringsAreBinaryLengthDelimited() {
        var p = new RespParser();
        feed(p, "*2\r\n$4\r\nECHO\r\n$11\r\nhas\r\ncrlf!!\r\n");
        assertEquals(List.of("ECHO", "has\r\ncrlf!!"), p.next());
    }

    @Test
    public void rejectsMalformedInput() {
        var p = new RespParser();
        feed(p, "*1\r\n$abc\r\n");
        try {
            p.next();
            throw new AssertionError("expected ProtocolException");
        } catch (RespParser.ProtocolException expected) { /* ok */ }
    }
}
