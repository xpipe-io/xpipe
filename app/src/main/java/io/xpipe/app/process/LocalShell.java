package io.xpipe.app.process;

import io.xpipe.app.core.check.AppSlowShellDialog;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.ErrorEventFactory;

import lombok.SneakyThrows;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class LocalShell {

    private static ShellControl local;
    private static ShellControl localPowershell;
    private static ShellControl localPowershellHandle;
    private static boolean powershellInitialized;
    private static final Map<Object, ShellControl> localShellInstances = new HashMap<>();

    public static ShellControl getInstance() throws Exception {
        return ProcModuleProvider.get().createLocalProcessControl(true).start();
    }

    public static synchronized ShellControl getInstance(Object key) throws Exception {
        var found = localShellInstances.get(key);
        if (found != null) {
            return found.start();
        }

        var sc = ProcModuleProvider.get().createLocalProcessControl(true).start();
        localShellInstances.put(key, sc);
        return sc;
    }

    public static synchronized boolean isInitialized() {
        return local != null;
    }

    public static synchronized ShellControl init() throws Exception {
        if (local == null) {
            var start = System.nanoTime();
            local = ProcModuleProvider.get().createLocalProcessControl(false).start();
            AppSlowShellDialog.showIfNeeded(local.getShellDialect(), Duration.ofNanos(System.nanoTime() - start));
        }
        return local;
    }

    public static synchronized void reset(boolean force) {
        if (local != null) {
            local.finalize(force);
            local = null;
        }
        if (localPowershell != null) {
            localPowershell.finalize(force);
            localPowershell = null;
            localPowershellHandle = null;
        }
        powershellInitialized = false;

        localShellInstances.values().forEach(sc -> sc.finalize(force));
        localShellInstances.clear();

        LocalShellPool.reset(force);
    }

    public static synchronized Optional<ShellControl> getLocalPowershell() {
        if (local != null && ShellDialects.isPowershell(local)) {
            return Optional.of(new StubShellControl(local));
        }

        try {
            if (powershellInitialized) {
                return Optional.ofNullable(localPowershellHandle != null ? localPowershellHandle.start() : null);
            }

            powershellInitialized = true;
            localPowershell =
                    ProcModuleProvider.get().createLocalProcessControl(false).subShell(ShellDialects.POWERSHELL);
            localPowershell.start();
            localPowershell.getShellDialect().getDumbMode().throwIfUnsupported();
            // Shared instance, so callers must not be able to close it
            localPowershellHandle = new StubShellControl(localPowershell);
        } catch (Exception ex) {
            if (localPowershell != null) {
                localPowershell.kill();
            }
            localPowershell = null;
            localPowershellHandle = null;
            ErrorEventFactory.fromThrowable(ex)
                    .description("Failed to start local powershell process")
                    .handle();
        }

        return Optional.ofNullable(localPowershellHandle);
    }

    @SneakyThrows
    public static ShellControl getShell() {
        if (local == null) {
            throw new IllegalStateException("Local shell not initialized yet");
        }

        return local.start();
    }

    public static ShellDialect getDialect() {
        return ProcModuleProvider.get().getEffectiveLocalDialect();
    }
}
