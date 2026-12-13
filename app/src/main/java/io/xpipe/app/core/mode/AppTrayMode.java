package io.xpipe.app.core.mode;

import io.xpipe.app.core.AppTray;
import io.xpipe.app.issue.*;
import io.xpipe.app.platform.PlatformInit;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.util.OsType;

import java.awt.*;

public class AppTrayMode extends AppOperationMode {

    @Override
    public boolean isSupported() {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            return false;
        }

        try {
            return Desktop.isDesktopSupported() && SystemTray.isSupported();
        } catch (LinkageError e) {
            // The awt library can be blocked, e.g. by Windows application control
            ErrorEventFactory.fromThrowable(e).discard().handle();
            return false;
        }
    }

    @Override
    public void onSwitchTo() throws Throwable {
        AppOperationMode.BACKGROUND.onSwitchTo();
        PlatformInit.init(true);

        PlatformThread.runLaterIfNeededBlocking(() -> {
            if (AppTray.get() == null) {
                TrackEvent.info("Initializing tray");
                AppTray.init();
            }

            AppTray.get().show();
            TrackEvent.info("Finished tray initialization");
        });
    }

    @Override
    public String getId() {
        return "tray";
    }

    @Override
    public void onSwitchFrom() {
        // When changing between modes, close tray instantly
        // Otherwise, the background mode shutdown closes this
        if (!AppOperationMode.isInShutdown()) {
            if (AppTray.get() != null) {
                PlatformThread.runLaterIfNeededBlocking(() -> AppTray.get().hide());
            }
        }
    }

    private final ErrorHandler errorHandler = new SyncErrorHandler(event -> {
        new LogErrorHandler().handle(event);
        // Check if tray initialization is finished
        if (AppTray.get() != null) {
            AppTray.get().getErrorHandler().handle(event);
        }
        ErrorAction.ignore().handle(event);
    });

    @Override
    public ErrorHandler getErrorHandler() {
        return errorHandler;
    }

    @Override
    public void finalTeardown() throws Throwable {
        onSwitchFrom();
        BACKGROUND.finalTeardown();
    }
}
