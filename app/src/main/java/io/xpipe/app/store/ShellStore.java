package io.xpipe.app.store;

import io.xpipe.app.fs.FileSystem;
import io.xpipe.app.fs.ShellFileSystem;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellControlFunction;
import io.xpipe.app.process.ShellControlParentStoreFunction;
import io.xpipe.app.process.StubShellControl;

public interface ShellStore
        extends DataStore,
                FileSystemStore,
                ValidatableStore,
                SingletonSessionStore<ShellStoreSession>,
                RawShellSessionStore {

    default ShellControl getOrStartSession() throws Exception {
        // Check if the cache is not available
        if (!canCacheToStorage()) {
            return standaloneControl().start();
        }

        ShellControl control;
        boolean existing = false;
        synchronized (this) {
            var existingSession = getSession();
            if (existingSession != null) {
                existingSession.getShellControl().refreshRunningState();
                if (!existingSession.checkAliveQuiet()) {
                    // Failing to tear down a dead shell should not prevent starting a new one
                    try {
                        stopSessionIfNeeded();
                    } catch (Exception ex) {
                        ErrorEventFactory.fromThrowable(ex).omit().handle();
                    }
                } else {
                    existing = true;
                }
            }

            var session = existing ? existingSession : startSessionIfNeeded();
            control = session.getShellControl();
        }

        // Waiting can take long, so don't block other session operations on this store
        if (existing) {
            control.waitForSubShellExit();
        }
        return control;
    }

    @Override
    default ShellStoreSession newSession() {
        var func = shellFunction();
        return new ShellStoreSession(() -> new StubShellControl(func.control()));
    }

    @Override
    default Class<?> getSessionClass() {
        return ShellStoreSession.class;
    }

    @Override
    default FileSystem createFileSystem() throws Exception {
        var func = shellFunction();
        return new ShellFileSystem(func.control());
    }

    ShellControlFunction shellFunction();


    @Override
    default void validate() throws Exception {
        try (var ignored = tempControl().start()) {}
    }

    default ShellControl standaloneControl() throws Exception {
        return shellFunction().control();
    }

    default ShellControl tempControl() throws Exception {
        if (isSessionRunning()) {
            return getOrStartSession();
        }

        var func = shellFunction();
        if (!(func instanceof ShellControlParentStoreFunction p)) {
            return func.control();
        }

        // Don't reuse local shell
        var parentSc = p.getParentStore() instanceof LocalStore l
                ? l.standaloneControl()
                : p.getParentStore().getOrStartSession();
        return p.control(parentSc);
    }
}
