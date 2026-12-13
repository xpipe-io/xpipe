package io.xpipe.app.beacon.mcp;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class McpCancellation {

    private static final Map<String, McpCancellation> RUNNING = new ConcurrentHashMap<>();

    private static String getKey(String sessionId, Object requestId) {
        // Request ids are only unique within a session
        return sessionId + "/" + requestId;
    }

    public static McpCancellation register(String sessionId, Object requestId) {
        var cancellation = new McpCancellation();
        RUNNING.put(getKey(sessionId, requestId), cancellation);
        return cancellation;
    }

    public static void unregister(String sessionId, Object requestId) {
        RUNNING.remove(getKey(sessionId, requestId));
    }

    public static void cancel(String sessionId, Object requestId) {
        var cancellation = RUNNING.remove(getKey(sessionId, requestId));
        if (cancellation != null) {
            cancellation.cancel();
        }
    }

    private boolean cancelled;
    private Runnable onCancel;

    public synchronized boolean isCancelled() {
        return cancelled;
    }

    public synchronized void setOnCancel(Runnable onCancel) {
        this.onCancel = onCancel;
        if (cancelled && onCancel != null) {
            onCancel.run();
        }
    }

    private synchronized void cancel() {
        if (cancelled) {
            return;
        }

        cancelled = true;
        if (onCancel != null) {
            onCancel.run();
        }
    }
}
