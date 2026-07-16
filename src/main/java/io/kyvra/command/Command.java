package io.kyvra.command;

import io.kyvra.protocol.Reply;

import java.util.List;

/**
 * Command pattern: every server verb (GET, SET, EXPIRE...) is an object with
 * a uniform execute contract, registered by name in {@link CommandRegistry}.
 * Adding a verb means adding one class and one registry line — the
 * networking, parsing and persistence layers never change.
 */
public interface Command {

    /** @param args full argument list including the command name at index 0 */
    Reply execute(List<String> args, CommandContext ctx);

    /** Whether successful executions must be persisted to the append-only file. */
    default boolean mutates() { return false; }
}
