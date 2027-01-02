package io.xpipe.app.agent;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.store.StoreSession;
import io.xpipe.app.terminal.TerminalProxyManager;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableValue;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

public class AgentProxyManager {

    private static UUID tunnelProxy;
    private static volatile StoreSession tunnel;
    private static volatile AppLayoutModel.QueueEntry forwardedEntry;

    private static final BooleanProperty tunnelRunning = new SimpleBooleanProperty();

    public static ObservableValue<Boolean> tunnelRunningProperty() {
        return tunnelRunning;
    }

    public static void init() {
        AppPrefs.get().agentProxy().addListener((observable, oldValue, newValue) -> {
            // The lock is held while a tunnel is starting, which can take a while
            ThreadHelper.runAsync(() -> {
                synchronized (AgentProxyManager.class) {
                    if (tunnel != null && !tunnelProxy.equals(AppPrefs.get().agentProxy().getValue())) {
                        stopTunnel();
                    }
                }
            });
        });
    }

    public static boolean canUseAsProxy(DataStoreEntryRef<ShellStore> ref) {
        // Whether the MCP server is reachable can only be determined once connected
        return ref.get().getValidity().isUsable();
    }

    public static Optional<DataStoreEntryRef<ShellStore>> getProxy() {
        synchronized (AgentProxyManager.class) {
            if (tunnel != null && !tunnelProxy.equals(AppPrefs.get().agentProxy().getValue())) {
                stopTunnel();
            }
        }

        if (!isProxyConfigured()) {
            return Optional.empty();
        }

        var uuid = AppPrefs.get().agentProxy().getValue();
        // Silently falling back to the local system would defeat the purpose of the proxy
        var entry = DataStorage.get()
                .getStoreEntryIfPresent(uuid)
                .orElseThrow(() -> ErrorEventFactory.expected(
                        new IllegalStateException("The configured agent proxy connection does not exist anymore")));
        if (!(entry.getStore() instanceof ShellStore)) {
            throw ErrorEventFactory.expected(new IllegalStateException(
                    "The configured agent proxy " + entry.getName() + " is not a shell connection"));
        }
        return Optional.of(entry.ref());
    }

    public static ShellControl getShellControl(DataStoreEntryRef<ShellStore> proxy) throws Exception {
        if (proxy == null) {
            return LocalShell.getShell();
        }

        var name = DataStorage.get().getStoreEntryDisplayName(proxy.get());
        ShellControl sc;
        try {
            sc = proxy.getStore().getOrStartSession();
        } catch (ProcessOutputException ex) {
            // The connection error on its own doesn't indicate that it belongs to the proxy and not the target system
            throw ProcessOutputException.withPrefix("Failed to connect to the agent proxy " + name, ex);
        }

        var dumbMode = sc.getShellDialect().getDumbMode();
        if (!dumbMode.supportsAnyPossibleInteraction()) {
            var message = "The agent proxy " + name + " can't be used to run agents as it does not have a supported shell";
            try {
                dumbMode.throwIfUnsupported();
            } catch (UnsupportedOperationException ex) {
                message += ": " + ex.getMessage();
            }
            throw ErrorEventFactory.expected(new IllegalStateException(message));
        }
        return sc;
    }

    public static boolean supportsLocalSandbox(ShellControl sc) {
        return sc.getLocalSystemAccess().supportsAnyAccess();
    }

    public static boolean isProxyConfigured() {
        var uuid = AppPrefs.get().agentProxy().getValue();
        return uuid != null && !DataStorage.get().local().getUuid().equals(uuid);
    }

    public static boolean isLocalSandboxApplicable() {
        if (!isProxyConfigured()) {
            return true;
        }

        var entry = DataStorage.get()
                .getStoreEntryIfPresent(AppPrefs.get().agentProxy().getValue())
                .filter(e -> e.getStore() instanceof ShellStore)
                .orElse(null);
        if (entry == null) {
            return false;
        }

        var store = (ShellStore) entry.getStore();
        var session = store.isSessionRunning() ? store.getSession() : null;
        if (session != null) {
            return supportsLocalSandbox(session.getShellControl());
        }

        // Starting a session is not possible here, but local WSL distributions are known to have access
        return TerminalProxyManager.canUseAsProxy(entry.ref());
    }

    public static void prepareMcpAccess(DataStoreEntryRef<ShellStore> proxy, ShellControl sc) throws Exception {
        if (sc.getLocalSystemAccess().supportsSharedNetwork()) {
            return;
        }

        var name = DataStorage.get().getStoreEntryDisplayName(proxy.get());
        if (!ProcModuleProvider.get().supportsReverseTunnel(proxy.getStore())) {
            throw ErrorEventFactory.expected(new IllegalStateException("The agent proxy " + name
                    + " does not share its network with the local system, so agents can't reach the MCP server directly."
                    + " For remote agent proxy systems, use an SSH connection, which forwards the MCP server port automatically."
                    + " For WSL, enable the mirrored networking mode"));
        }

        synchronized (AgentProxyManager.class) {
            var uuid = proxy.get().getUuid();
            if (tunnel != null && !uuid.equals(tunnelProxy)) {
                stopTunnel();
            }

            if (tunnel == null) {
                // The same port on the remote side, so the MCP URL is identical
                var port = AppBeaconServer.get().getPort();
                var created = ProcModuleProvider.get().createReverseTunnel(proxy.getStore(), port, port);
                created.addListener(running -> {
                    // A stopped previous tunnel must not hide the entry of its replacement
                    if (created != tunnel) {
                        return;
                    }

                    PlatformThread.runLaterIfNeeded(() -> tunnelRunning.set(running));
                    if (running) {
                        if (forwardedEntry == null) {
                            // Stays until the tunnel stops, so clicking it doesn't dismiss it
                            forwardedEntry = new AppLayoutModel.QueueEntry(
                                    AppI18n.observable("agentProxyMcpForwarded"),
                                    new LabelGraphic.IconGraphic("mdi2l-lan-check"),
                                    () -> false);
                        }
                        AppLayoutModel.get().showQueueEntry(forwardedEntry, null, false);
                    } else if (forwardedEntry != null) {
                        forwardedEntry.hide();
                    }
                });
                tunnel = created;
                tunnelProxy = uuid;
            }

            // Also restarts a tunnel that has died in the meantime
            tunnel.start();
        }
    }

    public static void startMcpAccess() throws Exception {
        var proxy = getProxy().orElse(null);
        if (proxy == null) {
            return;
        }

        prepareMcpAccess(proxy, getShellControl(proxy));
        // With a tunnel, the entry is shown for as long as it is running
        if (tunnel == null) {
            AppLayoutModel.get()
                    .showQueueEntry(
                            AppLayoutModel.QueueEntry.ofNotification("agentProxyMcpForwarded", "mdi2l-lan-check"),
                            Duration.ofSeconds(15),
                            true);
        }
    }

    public static void stopMcpAccess() {
        synchronized (AgentProxyManager.class) {
            if (tunnel != null) {
                stopTunnel();
            }
        }
    }

    private static void stopTunnel() {
        var toStop = tunnel;
        tunnel = null;
        tunnelProxy = null;
        PlatformThread.runLaterIfNeeded(() -> tunnelRunning.set(false));
        if (forwardedEntry != null) {
            forwardedEntry.hide();
        }
        ThreadHelper.runAsync(() -> {
            try {
                toStop.stop();
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
            }
        });
    }
}
