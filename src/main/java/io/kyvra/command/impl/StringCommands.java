package io.kyvra.command.impl;

import io.kyvra.command.Command;
import io.kyvra.command.CommandContext;
import io.kyvra.core.ValueEntry;
import io.kyvra.protocol.Reply;

import java.util.List;

/** String-family verbs: SET, GET, INCR/DECR(BY), APPEND, STRLEN. */
public final class StringCommands {

    private StringCommands() {}

    /**
     * SET key value [EX seconds | PX millis | PXAT unix-millis]
     * PXAT is the absolute form used internally by the AOF for replay safety.
     */
    public static final class Set implements Command {
        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 3 && args.size() != 5) return Reply.wrongArgs("set");
            long expireAt = ValueEntry.NO_EXPIRY;
            if (args.size() == 5) {
                long amount;
                try {
                    amount = Long.parseLong(args.get(4));
                } catch (NumberFormatException e) {
                    return Reply.error("ERR value is not an integer or out of range");
                }
                expireAt = switch (args.get(3).toUpperCase()) {
                    case "EX"   -> System.currentTimeMillis() + amount * 1000;
                    case "PX"   -> System.currentTimeMillis() + amount;
                    case "PXAT" -> amount;
                    default     -> Long.MIN_VALUE;
                };
                if (expireAt == Long.MIN_VALUE) return Reply.error("ERR syntax error");
            }
            boolean stored = ctx.store().set(args.get(1), args.get(2), expireAt);
            return stored ? Reply.ok()
                          : Reply.error("OOM command not allowed when used memory > 'max-memory'");
        }
    }

    /** GET key */
    public static final class Get implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 2) return Reply.wrongArgs("get");
            String value = ctx.store().get(args.get(1));
            if (value == null) { ctx.stats().miss(); return Reply.nil(); }
            ctx.stats().hit();
            return Reply.bulk(value);
        }
    }

    /** One implementation backs INCR, DECR, INCRBY and DECRBY. */
    public static final class IncrBy implements Command {
        private final int sign;
        private final boolean fixedStep; // true for INCR/DECR (step of exactly 1)

        public IncrBy(int sign, boolean fixedStep) {
            this.sign = sign;
            this.fixedStep = fixedStep;
        }

        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            int expected = fixedStep ? 2 : 3;
            if (args.size() != expected) return Reply.wrongArgs(args.get(0));
            try {
                long step = fixedStep ? 1 : Long.parseLong(args.get(2));
                return Reply.integer(ctx.store().incrBy(args.get(1), sign * step));
            } catch (NumberFormatException e) {
                return Reply.error("ERR value is not an integer or out of range");
            } catch (ArithmeticException e) {
                return Reply.error("ERR increment or decrement would overflow");
            }
        }
    }

    /** APPEND key value — returns the new length. */
    public static final class Append implements Command {
        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 3) return Reply.wrongArgs("append");
            return Reply.integer(ctx.store().append(args.get(1), args.get(2)));
        }
    }

    /** STRLEN key */
    public static final class Strlen implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 2) return Reply.wrongArgs("strlen");
            String value = ctx.store().get(args.get(1));
            return Reply.integer(value == null ? 0 : value.length());
        }
    }
}
