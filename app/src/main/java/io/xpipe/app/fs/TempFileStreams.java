package io.xpipe.app.fs;

import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.util.FailableConsumer;
import io.xpipe.app.util.FailableFunction;

import lombok.SneakyThrows;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;

public class TempFileStreams {

    public static InputStream openInput(FailableConsumer<Path, Exception> download) throws Exception {
        var temp = AppLocalTemp.createTempFile(null, null);
        try {
            download.accept(temp);
            return new FilterInputStream(new BufferedInputStream(Files.newInputStream(temp))) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        deleteTemp(temp);
                    }
                }
            };
        } catch (Exception e) {
            deleteTemp(temp);
            throw e;
        }
    }

    public static OutputStream openOutput(long totalBytes, FailableConsumer<Path, Exception> upload)
            throws IOException {
        return openOutput(totalBytes, out -> out, upload);
    }

    public static OutputStream openOutput(
            long totalBytes,
            FailableFunction<OutputStream, OutputStream, IOException> wrap,
            FailableConsumer<Path, Exception> upload)
            throws IOException {
        var temp = AppLocalTemp.createTempFile(null, null);
        OutputStream base = null;
        OutputStream out;
        try {
            base = new BufferedOutputStream(Files.newOutputStream(temp));
            out = wrap.apply(base);
        } catch (Exception e) {
            if (base != null) {
                try {
                    base.close();
                } catch (IOException ce) {
                    e.addSuppressed(ce);
                }
            }
            deleteTemp(temp);
            throw e;
        }

        return new FilterOutputStream(out) {
            private boolean closed;
            private long written;

            @Override
            public void write(int b) throws IOException {
                out.write(b);
                written++;
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
                written += len;
            }

            @SneakyThrows
            @Override
            public void close() {
                if (closed) {
                    return;
                }
                closed = true;

                try {
                    super.close();
                    // Don't replace the target with a partial file if the transfer was interrupted
                    if (written != totalBytes) {
                        throw new IOException("Input ended with " + (totalBytes - written) + " bytes remaining");
                    }
                    upload.accept(temp);
                } finally {
                    deleteTemp(temp);
                }
            }
        };
    }

    private static void deleteTemp(Path temp) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException ignored) {
        }
    }
}
