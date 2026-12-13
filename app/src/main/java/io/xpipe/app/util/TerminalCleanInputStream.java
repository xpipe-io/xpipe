package io.xpipe.app.util;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

// Removes terminal escape sequences and converts CRLF line endings
// Based on https://github.com/kilobyte/colorized-logs/blob/master/ansi2txt.c, extended to the full sequence syntax
public class TerminalCleanInputStream extends FilterInputStream {

    private static final int NONE = -2;

    private int lookahead = NONE;

    public TerminalCleanInputStream(InputStream in) {
        super(in);
    }

    @Override
    public int read() throws IOException {
        while (true) {
            int b;
            if (lookahead != NONE) {
                b = lookahead;
                lookahead = NONE;
            } else {
                b = in.read();
            }

            if (b == 13) {
                // Waiting for the next byte would hold back the output before a carriage return that is not
                // followed by anything for a while, e.g. a progress display
                if (in.available() == 0) {
                    return 13;
                }

                var next = in.read();
                if (next == 10) {
                    return 10;
                }

                lookahead = next;
                return 13;
            }

            if (b != 27) {
                return b;
            }

            b = in.read();
            if (b == '[') {
                // Parameter bytes, intermediate bytes, and a final byte
                do {
                    b = in.read();
                } while (b >= 0x30 && b <= 0x3F);
                while (b >= 0x20 && b <= 0x2F) {
                    b = in.read();
                }
                // A malformed sequence might be followed by regular output, e.g. a line break, which is kept
                if (b < 0x40 || b > 0x7E) {
                    lookahead = b;
                }
                continue;
            } else if (b == ']') {
                b = in.read();
                if (b >= '0' && b <= '9') {
                    b = skipControlString(true);
                } else if (b == 'P') {
                    // The Linux console palette sequence has a fixed length and no terminator
                    for (int i = 0; i < 7 && b != -1; i++) {
                        b = in.read();
                    }
                }
            } else if (b == 'P' || b == 'X' || b == '^' || b == '_') {
                b = skipControlString(false);
            } else if (b >= 0x20 && b <= 0x2F) {
                // Intermediate bytes followed by a final byte, e.g. character set designations
                do {
                    b = in.read();
                } while (b >= 0x20 && b <= 0x2F);
                if (b < 0x30 || b > 0x7E) {
                    lookahead = b;
                    continue;
                }
            }

            if (b == -1) {
                return -1;
            }
        }
    }

    // Skips the content of a control string up to and including its terminator
    private int skipControlString(boolean belTerminates) throws IOException {
        while (true) {
            var b = in.read();
            if (b == -1 || (belTerminates && b == 7)) {
                return b;
            }
            if (b == 27) {
                return in.read();
            }
        }
    }

    @Override
    public int read(byte[] buffer, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }

        var c = read();
        if (c == -1) {
            return -1;
        }

        buffer[off] = (byte) c;
        var count = 1;
        // Only read more if it doesn't block, so that available output is passed on immediately
        while (count < len && (lookahead != NONE || in.available() > 0)) {
            c = read();
            if (c == -1) {
                break;
            }
            buffer[off + count++] = (byte) c;
        }
        return count;
    }

    @Override
    public int available() throws IOException {
        return lookahead >= 0 ? 1 : in.available();
    }

    @Override
    public long skip(long n) throws IOException {
        var skipped = 0L;
        while (skipped < n && read() != -1) {
            skipped++;
        }
        return skipped;
    }

    @Override
    public boolean markSupported() {
        return false;
    }
}
