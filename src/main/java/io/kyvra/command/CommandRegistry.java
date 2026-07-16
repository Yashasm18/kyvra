package io.kyvra.command;

import io.kyvra.command.impl.KeyCommands;
import io.kyvra.command.impl.ServerCommands;
import io.kyvra.command.impl.StringCommands;
import io.kyvra.persistence.AofWriter;
import io.kyvra.protocol.Reply;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Name -> command dispatch table plus the single choke point where mutating
 * commands are journaled to the AOF *after* they succeed (so a failed write,
 * e.g. one rejected by the eviction policy, is never persisted).
 */
public final class CommandRegistry {

    private final Map<String, Command> commands = new HashMap<>();
    private final CommandContext ctx;

    public CommandRegistry(CommandContext ctx) {
        this.ctx = ctx;
        // Strings
        register("SET",       new StringCommands.Set());
        register("GET",       new StringCommands.Get());
        register("INCR",      new StringCommands.IncrBy(+1, true));
        register("DECR",      new StringCommands.IncrBy(-1, true));
        register("INCRBY",    new StringCommands.IncrBy(+1, false));
        register("DECRBY",    new StringCommands.IncrBy(-1, false));
        register("APPEND",    new StringCommands.Append());
        register("STRLEN",    new StringCommands.Strlen());
        // Keys
        register("DEL",       new KeyCommands.Del());
        register("EXISTS",    new KeyCommands.Exists());
        register("EXPIRE",    new KeyCommands.Expire());
        register("PEXPIREAT", new KeyCommands.PExpireAt());
        register("PERSIST",   new KeyCommands.Persist());
        register("TTL",       new KeyCommands.Ttl(1000));
        register("PTTL",      new KeyCommands.Ttl(1));
        register("KEYS",      new KeyCommands.Keys());
        // Server
        register("PING",      new ServerCommands.Ping());
        register("ECHO",      new ServerCommands.Echo());
        register("DBSIZE",    new ServerCommands.DbSize());
        register("FLUSHALL",  new ServerCommands.FlushAll());
        register("INFO",      new ServerCommands.Info());
        register("COMMAND",   (args, c) -> Reply.array(List.of())); // client handshake no-op
        register("QUIT",      (args, c) -> Reply.ok());
    }

    private void register(String name, Command command) {
        commands.put(name, command);
    }

    /** Executes one parsed request and returns the reply to serialize. */
    public Reply dispatch(List<String> args) {
        if (args.isEmpty()) return Reply.error("ERR empty command");
        String name = args.get(0).toUpperCase(Locale.ROOT);
        Command command = commands.get(name);
        if (command == null) {
            return Reply.error("ERR unknown command '" + args.get(0) + "'");
        }
        ctx.stats().commandProcessed();
        try {
            Reply reply = command.execute(args, ctx);
            AofWriter aof = ctx.aof();
            if (aof != null && command.mutates() && !(reply instanceof Reply.Err)) {
                aof.append(canonicalForAof(name, args));
            }
            return reply;
        } catch (RuntimeException e) {
            return Reply.error("ERR " + e.getMessage());
        }
    }

    /**
     * Rewrites relative-time commands into absolute-time form before
     * journaling, so replaying the log later (when the wall clock has moved)
     * reproduces the same state. SET ... EX and EXPIRE both become PEXPIREAT.
     */
    private static List<String> canonicalForAof(String name, List<String> args) {
        return switch (name) {
            case "EXPIRE" -> {
                long at = System.currentTimeMillis() + Long.parseLong(args.get(2)) * 1000;
                yield List.of("PEXPIREAT", args.get(1), Long.toString(at));
            }
            case "SET" -> {
                if (args.size() == 5 && args.get(3).equalsIgnoreCase("EX")) {
                    long at = System.currentTimeMillis() + Long.parseLong(args.get(4)) * 1000;
                    yield List.of("SET", args.get(1), args.get(2), "PXAT", Long.toString(at));
                }
                yield args;
            }
            default -> args;
        };
    }
}
