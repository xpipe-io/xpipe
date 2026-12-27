package io.xpipe.app.terminal;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.ThreadHelper;

import lombok.Value;

import java.util.*;

public class TerminalMultiplexerManager {

    // Values can be null, so we can't use a concurrent map
    private static final Map<UUID, Target> connectionHubRequests =
            Collections.synchronizedMap(new HashMap<>());
    private static volatile UUID pendingMultiplexerLaunch;
    private static volatile UUID runningMultiplexerContainer;
    private static volatile Target runningMultiplexer;
    private static Boolean availableOnWindows;

    // A multiplexer session only exists in the terminal environment it was started in
    @Value
    private static class Target {

        TerminalMultiplexer multiplexer;
        UUID host;

        boolean matches(Target other) {
            return other != null && multiplexer == other.multiplexer && Objects.equals(host, other.host);
        }
    }

    private static Optional<Target> getEffectiveTarget() {
        var host = TerminalProxyManager.hasConfiguredProxy()
                ? AppPrefs.get().terminalProxy().getValue()
                : null;
        return getEffectiveMultiplexer().map(m -> new Target(m, host));
    }

    public static void registerMultiplexerContainerLaunch(UUID uuid) {
        var multiplexer = getEffectiveTarget().orElse(null);
        pendingMultiplexerLaunch = uuid;
        var listener = new TerminalView.Listener() {

            private boolean opened;

            @Override
            public void onSessionOpened(TerminalView.ShellSession session) {
                if (session.getRequest().equals(uuid)) {
                    if (uuid.equals(pendingMultiplexerLaunch)) {
                        pendingMultiplexerLaunch = null;
                    }
                    runningMultiplexerContainer = uuid;
                    runningMultiplexer = multiplexer;
                    opened = true;
                }
            }

            @Override
            public void onSessionClosed(TerminalView.ShellSession session) {
                // Unrelated sessions might close while the multiplexer container is still starting up
                if (!opened) {
                    return;
                }

                // Technically, due to how multiplexers handle, this can only be 0 or 1
                // as it only tracks the base shell session the multiplexer runs in
                // Sessions launched without a multiplexer are also registered with a null value, so skip those
                var left = TerminalView.get().getSessions().stream()
                        .filter(shellSession -> {
                            return connectionHubRequests.get(shellSession.getRequest()) != null
                                    && shellSession.getTerminal().isRunning();
                        })
                        .count();
                if (left == 0) {
                    runningMultiplexerContainer = null;
                    runningMultiplexer = null;
                    TerminalView.get().removeListener(this);
                }
            }
        };
        TerminalView.get().addListener(listener);
    }

    public static boolean isAvailableOnWindows() {
        if (availableOnWindows != null) {
            return availableOnWindows;
        }

        try {
            return (availableOnWindows =
                    ExecutableLookup.isInLocalPath("zellij") || ExecutableLookup.isInLocalPath("herdr"));
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return (availableOnWindows = false);
        }
    }

    public static Optional<TerminalMultiplexer> getEffectiveMultiplexer() {
        var multiplexer = AppPrefs.get().terminalMultiplexer().getValue();
        if (multiplexer == null) {
            return Optional.empty();
        }

        var terminal = AppPrefs.get().terminalType().getValue();
        if (!(terminal instanceof TrackableTerminalType)) {
            return Optional.empty();
        }

        // Don't apply multiplexer on webtop if it is not installed yet
        if (AppDistributionType.get() == AppDistributionType.WEBTOP) {
            try {
                if (!multiplexer.isSupported()) {
                    return Optional.empty();
                }
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).handle();
            }
        }

        return Optional.of(multiplexer);
    }

    public static void waitForMultiplexerStartup() {
        var mult = getEffectiveTarget();
        if (mult.isEmpty()) {
            return;
        }

        // Step 1: Wait for currently opening multiplexer container shell
        if (pendingMultiplexerLaunch != null) {
            // Wait for max 30s
            // Multiplexer launches in WSL may take a while
            for (int i = 0; i < 300; i++) {
                if (pendingMultiplexerLaunch == null) {
                    break;
                }

                ThreadHelper.sleep(100);
            }

            // We timed out
            pendingMultiplexerLaunch = null;
        }

        // Step 2: Wait for first tab to open in multiplexer container to make sure that the session is started
        if (runningMultiplexerContainer != null && mult.get().matches(runningMultiplexer)) {
            // Wait for max 10s
            for (int j = 0; j < 100; j++) {
                if (getActiveMultiplexerSession().isPresent()) {
                    break;
                }

                ThreadHelper.sleep(100);
            }
        }
    }

    public static void registerSessionLaunch(TerminalLaunchConfiguration configuration) {
        var mult = getEffectiveTarget();

        for (TerminalPaneConfiguration pane : configuration.getPanes()) {
            connectionHubRequests.put(pane.getRequest(), mult.orElse(null));
        }
    }

    public static Optional<UUID> getActiveMultiplexerContainerRequest() {
        var mult = getEffectiveTarget();
        if (mult.isEmpty()) {
            return Optional.empty();
        }

        // Check for changed multiplexer
        var session = TerminalView.get().getSessions().stream()
                .filter(shellSession -> shellSession.getTerminal().isRunning()
                        && mult.get().matches(connectionHubRequests.get(shellSession.getRequest())))
                .findFirst();
        if (session.isEmpty()) {
            return Optional.empty();
        }

        return Optional.ofNullable(runningMultiplexerContainer);
    }

    public static Optional<TerminalView.TerminalSession> getActiveMultiplexerSession() {
        var mult = getEffectiveTarget();
        if (mult.isEmpty()) {
            return Optional.empty();
        }

        var session = TerminalView.get().getSessions().stream()
                .filter(shellSession -> shellSession.getTerminal().isRunning()
                        && mult.get().matches(connectionHubRequests.get(shellSession.getRequest())))
                .findFirst();
        return session.map(shellSession -> shellSession.getTerminal());
    }
}
