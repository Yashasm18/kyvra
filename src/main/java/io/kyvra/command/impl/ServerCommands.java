package io.kyvra.command.impl;

import io.kyvra.command.Command;
import io.kyvra.command.CommandContext;
import io.kyvra.config.ServerConfig;
import io.kyvra.protocol.Reply;

import java.util.List;

/** Server/administrative verbs: PING, ECHO, DBSIZE, FLUSHALL, INFO. */
public final class ServerCommands {

    private ServerCommands() {}

    public static final class Ping implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            return args.size() > 1 ? Reply.bulk(args.get(1)) : Reply.pong();
        }
    }

    public static final class Echo implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            return args.size() == 2 ? Reply.bulk(args.get(1)) : Reply.wrongArgs("echo");
        }
    }

    public static final class DbSize implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            return Reply.integer(ctx.store().size());
        }
    }

    public static final class FlushAll implements Command {
        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            ctx.store().flushAll();
            return Reply.ok();
        }
    }

    public static final class Info implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            var s = ctx.stats();
            String body = """
                    # Server
                    kyvra_version:%s
                    uptime_in_seconds:%d
                    io_threads:%d
                    shards:%d

                    # Clients
                    connected_clients:%d
                    total_connections_received:%d

                    # Memory
                    used_memory_estimate:%d
                    max_memory:%d
                    eviction_policy:%s

                    # Stats
                    total_commands_processed:%d
                    keyspace_hits:%d
                    keyspace_misses:%d
                    expired_keys:%d
                    evicted_keys:%d

                    # Keyspace
                    keys:%d
                    """.formatted(
                    ServerConfig.VERSION,
                    s.uptimeSeconds(),
                    ctx.config().ioThreads(),
                    ctx.config().shards(),
                    s.activeConnections(),
                    s.totalConnections(),
                    ctx.store().usedMemory(),
                    ctx.config().maxMemoryBytes(),
                    ctx.config().eviction(),
                    s.commands(),
                    s.hits(),
                    s.misses(),
                    s.expired(),
                    s.evicted(),
                    ctx.store().size());
            return Reply.bulk(body);
        }
    }
}
