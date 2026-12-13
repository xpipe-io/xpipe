package io.xpipe.app.store;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.FailableSupplier;

import lombok.Getter;

import java.time.Duration;

@Getter
public class ShellStoreSession extends StoreSession {

    private final FailableSupplier<ShellControl> supplier;
    private volatile ShellControl shellControl;

    public ShellStoreSession(FailableSupplier<ShellControl> supplier) {
        this.supplier = supplier;
    }

    private ShellControl createControl() throws Exception {
        var pc = supplier.get();
        pc.onStartupFail(ignored -> {
            listener.onStateChange(false);
        });
        pc.onInit(ignored -> {
            listener.onStateChange(true);
        });
        pc.onKill(() -> {
            listener.onStateChange(false);
        });
        // Listen for parent exit as onExit is called before exit is completed
        // In case it is stuck, we would not get the right status otherwise
        pc.getParentControl().ifPresent(p -> {
            p.onExit(ignored -> {
                listener.onStateChange(false);
            });
        });
        pc.onExit(ignored -> {
            listener.onStateChange(false);
        });
        return pc;
    }

    public boolean isRunning() {
        if (shellControl == null) {
            return false;
        }

        return shellControl.isRunning(true);
    }

    public synchronized void start() throws Exception {
        if (shellControl != null && shellControl.isRunning(true)) {
            return;
        } else {
            stop();
        }

        try {
            shellControl = createControl();
            shellControl.start();

            var shouldAliveCheck = !shellControl.isLocal();
            var supportsAliveCheck =
                    shellControl.getShellDialect().getDumbMode().supportsAnyPossibleInteraction();
            if (shouldAliveCheck && supportsAliveCheck) {
                startAliveListener();
            }
        } catch (Exception ex) {
            try {
                stop();
            } catch (Exception stopEx) {
                ex.addSuppressed(stopEx);
            }
            throw ex;
        }
    }

    public synchronized void stop() throws Exception {
        if (shellControl == null) {
            return;
        }

        shellControl.shutdown();
    }

    @Override
    public boolean checkInactive() {
        if (shellControl == null) {
            return false;
        }

        var secs = AppPrefs.get() != null
                ? AppPrefs.get().backgroundSessionInactivityTimeout().getValue()
                : null;
        if (secs == null || secs <= 0) {
            return false;
        }

        if (secs < 30) {
            secs = 30;
        }

        return shellControl.isInactive(Duration.ofSeconds(secs));
    }

    @Override
    public boolean checkAlive() throws Exception {
        if (shellControl == null) {
            return false;
        }

        if (!shellControl.isRunning(true)) {
            return false;
        }

        // The process might still be alive while we can't communicate with it anymore
        if (shellControl.isAnyStreamClosed()) {
            return false;
        }

        // If a subshell is active, then we are alive
        if (shellControl.isSubShellActive()) {
            return true;
        }

        // Don't run commands while in startup / exit
        if (shellControl.isInitializing() || shellControl.isExiting()) {
            return true;
        }

        if (!shellControl.getShellDialect().getDumbMode().supportsAnyPossibleInteraction()) {
            return true;
        }

        try {
            // Don't print it constantly
            return shellControl
                    .command(CommandBuilder.of().add("echo", "xpipetest"))
                    .sensitive()
                    .noActivity()
                    .executeAndCheck();
        } catch (Exception ex) {
            throw ErrorEventFactory.expected(ex);
        }
    }
}
