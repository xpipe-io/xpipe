package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.terminal.TerminalView;
import io.xpipe.app.util.FilePath;

import lombok.Value;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class AgentSessionTracker {

    @Value
    private static class Session {
        UUID mcpSession;
        List<DataStoreEntry> entries;
        Runnable onRevoke;
    }

    @Value
    private static class Claim {
        FilePath directory;
        long time;
    }

    private static final Map<UUID, Session> sessions = new HashMap<>();
    private static final Map<UUID, Claim> claims = new HashMap<>();

    public static void init() {
        TerminalView.get().addListener(new TerminalView.Listener() {
            @Override
            public void onSessionClosed(TerminalView.ShellSession session) {
                revoke(session.getRequest());
            }
        });
    }

    public static void track(UUID request, UUID mcpSession, List<DataStoreEntry> entries, Runnable onRevoke) {
        synchronized (sessions) {
            sessions.put(request, new Session(mcpSession, List.copyOf(entries), onRevoke));
        }
    }

    // Agents read their configuration from files in their working directory when they start.
    // A launch for the same systems therefore waits until the agents launched before have connected, as they have
    // read the files by then
    public static FilePath claimDirectory(UUID request, FilePath base, String name) throws InterruptedException {
        var dir = base.join(name);
        while (true) {
            synchronized (sessions) {
                if (!isStarting(dir)) {
                    claims.put(request, new Claim(dir, System.currentTimeMillis()));
                    return dir;
                }
            }
            Thread.sleep(100);
        }
    }

    private static boolean isStarting(FilePath dir) {
        return claims.entrySet().stream().anyMatch(e -> {
            // An agent that doesn't connect in time, e.g. because it failed to start, is not waited for
            var claim = e.getValue();
            if (!claim.getDirectory().equals(dir) || System.currentTimeMillis() - claim.getTime() > 60_000) {
                return false;
            }

            // The session is only tracked once the launch has been prepared
            var session = sessions.get(e.getKey());
            return session == null
                    || (AppMcpServer.get() != null && AppMcpServer.get().isSessionStarting(session.getMcpSession()));
        });
    }

    public static boolean isTracked(UUID request) {
        synchronized (sessions) {
            return sessions.containsKey(request);
        }
    }

    public static List<DataStoreEntry> getEntries(UUID request) {
        synchronized (sessions) {
            var session = sessions.get(request);
            return session != null ? session.getEntries() : List.of();
        }
    }

    public static void revoke(UUID request) {
        Session session;
        synchronized (sessions) {
            claims.remove(request);
            session = sessions.remove(request);
        }
        if (session == null) {
            return;
        }

        if (AppMcpServer.get() != null) {
            AppMcpServer.get().revokeSession(session.getMcpSession());
        }
        session.getOnRevoke().run();
    }
}
