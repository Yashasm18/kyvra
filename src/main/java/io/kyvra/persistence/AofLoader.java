package io.kyvra.persistence;

import io.kyvra.command.CommandRegistry;
import io.kyvra.protocol.RespParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Rebuilds server state on startup by replaying the AOF through the normal
 * command pipeline. The journal is just RESP on disk, so the same
 * {@link RespParser} that reads sockets reads the file — one format, one
 * parser, zero duplicated logic. The registry passed in must be built with a
 * context whose AOF is null, otherwise replay would re-journal itself.
 */
public final class AofLoader {

    private AofLoader() {}

    /** @return number of commands replayed */
    public static long replay(Path aofPath, CommandRegistry replayRegistry) throws IOException {
        if (!Files.exists(aofPath)) return 0;
        long replayed = 0;
        RespParser parser = new RespParser();
        byte[] chunk = new byte[64 * 1024];
        try (InputStream in = Files.newInputStream(aofPath)) {
            int n;
            while ((n = in.read(chunk)) != -1) {
                parser.feed(chunk, n);
                List<String> command;
                while ((command = parser.next()) != null) {
                    replayRegistry.dispatch(command);
                    replayed++;
                }
            }
        }
        return replayed;
    }
}
