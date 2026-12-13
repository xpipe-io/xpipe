package io.xpipe.app.util;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

// Writing a file in place truncates it first, so a failed or interrupted write would leave it empty or incomplete
public class AtomicFileWriter {

    public static void write(Path file, FailableConsumer<Path, IOException> writer) throws IOException {
        var temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            writer.accept(temp);
        } catch (Throwable e) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }

        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void writeString(Path file, String content) throws IOException {
        write(file, temp -> Files.writeString(temp, content));
    }
}
