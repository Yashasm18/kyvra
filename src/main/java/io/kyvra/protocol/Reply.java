package io.kyvra.protocol;

import java.util.List;

/**
 * The set of reply types Kyvra can send back to a client, modeled as a sealed
 * hierarchy so the {@link RespWriter} can exhaustively switch over every case.
 *
 * <p>These map 1:1 onto RESP (REdis Serialization Protocol) wire types:
 * simple strings, errors, integers, bulk strings, arrays and the null bulk.</p>
 */
public sealed interface Reply {

    record SimpleString(String value) implements Reply {}

    record Err(String message) implements Reply {}

    record Int(long value) implements Reply {}

    record Bulk(String value) implements Reply {}

    record Nil() implements Reply {}

    record Multi(List<Reply> items) implements Reply {}

    // ---- Convenience factories / shared singletons -------------------------

    Reply OK   = new SimpleString("OK");
    Reply PONG = new SimpleString("PONG");
    Reply NIL  = new Nil();

    static Reply ok()                  { return OK; }
    static Reply pong()                { return PONG; }
    static Reply nil()                 { return NIL; }
    static Reply integer(long v)       { return new Int(v); }
    static Reply bulk(String v)        { return v == null ? NIL : new Bulk(v); }
    static Reply error(String msg)     { return new Err(msg); }
    static Reply array(List<Reply> xs) { return new Multi(xs); }

    static Reply wrongArgs(String command) {
        return new Err("ERR wrong number of arguments for '" + command.toLowerCase() + "' command");
    }
}
