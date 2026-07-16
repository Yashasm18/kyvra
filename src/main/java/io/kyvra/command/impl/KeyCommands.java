package io.kyvra.command.impl;

import io.kyvra.command.Command;
import io.kyvra.command.CommandContext;
import io.kyvra.protocol.Reply;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Key-lifecycle verbs: DEL, EXISTS, EXPIRE, PEXPIREAT, PERSIST, TTL/PTTL, KEYS. */
public final class KeyCommands {

    private KeyCommands() {}

    /** DEL key [key ...] — returns how many existed. */
    public static final class Del implements Command {
        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() < 2) return Reply.wrongArgs("del");
            long removed = 0;
            for (int i = 1; i < args.size(); i++) {
                if (ctx.store().delete(args.get(i))) removed++;
            }
            return Reply.integer(removed);
        }
    }

    /** EXISTS key [key ...] */
    public static final class Exists implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() < 2) return Reply.wrongArgs("exists");
            long found = 0;
            for (int i = 1; i < args.size(); i++) {
                if (ctx.store().exists(args.get(i))) found++;
            }
            return Reply.integer(found);
        }
    }

    /** EXPIRE key seconds */
    public static final class Expire implements Command {
        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 3) return Reply.wrongArgs("expire");
            try {
                long at = System.currentTimeMillis() + Long.parseLong(args.get(2)) * 1000;
                return Reply.integer(ctx.store().expireAt(args.get(1), at) ? 1 : 0);
            } catch (NumberFormatException e) {
                return Reply.error("ERR value is not an integer or out of range");
            }
        }
    }

    /** PEXPIREAT key unix-time-millis — absolute expiry, the AOF-safe form. */
    public static final class PExpireAt implements Command {
        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 3) return Reply.wrongArgs("pexpireat");
            try {
                long at = Long.parseLong(args.get(2));
                return Reply.integer(ctx.store().expireAt(args.get(1), at) ? 1 : 0);
            } catch (NumberFormatException e) {
                return Reply.error("ERR value is not an integer or out of range");
            }
        }
    }

    /** PERSIST key — removes the TTL. */
    public static final class Persist implements Command {
        @Override public boolean mutates() { return true; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 2) return Reply.wrongArgs("persist");
            return Reply.integer(ctx.store().persist(args.get(1)) ? 1 : 0);
        }
    }

    /** TTL (unit=1000) and PTTL (unit=1). Redis semantics: -1 no expiry, -2 missing. */
    public static final class Ttl implements Command {
        private final long unitMillis;

        public Ttl(long unitMillis) { this.unitMillis = unitMillis; }

        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 2) return Reply.wrongArgs(args.get(0));
            long millis = ctx.store().ttlMillis(args.get(1));
            if (millis < 0) return Reply.integer(millis);
            return Reply.integer(millis / unitMillis);
        }
    }

    /** KEYS pattern — glob matching with * and ? (O(n); fine for a cache, documented). */
    public static final class Keys implements Command {
        @Override public Reply execute(List<String> args, CommandContext ctx) {
            if (args.size() != 2) return Reply.wrongArgs("keys");
            Pattern pattern = globToRegex(args.get(1));
            List<Reply> matches = new ArrayList<>();
            for (String key : ctx.store().keys()) {
                if (pattern.matcher(key).matches()) matches.add(Reply.bulk(key));
            }
            return Reply.array(matches);
        }

        static Pattern globToRegex(String glob) {
            StringBuilder regex = new StringBuilder("^");
            for (char c : glob.toCharArray()) {
                switch (c) {
                    case '*' -> regex.append(".*");
                    case '?' -> regex.append('.');
                    default  -> regex.append(Pattern.quote(String.valueOf(c)));
                }
            }
            return Pattern.compile(regex.append('$').toString());
        }
    }
}
