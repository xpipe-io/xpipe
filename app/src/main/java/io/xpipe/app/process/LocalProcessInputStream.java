package io.xpipe.app.process;

import java.io.FilterInputStream;
import java.io.InputStream;

public abstract class LocalProcessInputStream extends FilterInputStream {

    protected LocalProcessInputStream(InputStream in) {
        super(in);
    }

    public abstract boolean bufferedAvailable();

    public abstract boolean isClosed();

    // Whether the stream ended because the process exited, as opposed to being closed from our side
    public abstract boolean isProcessExited();
}
