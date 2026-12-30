package io.xpipe.app.core.mode;

import io.xpipe.app.beacon.BeaconClientAotTrain;
import io.xpipe.app.core.*;
import io.xpipe.app.core.check.AppDebugModeCheck;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.ext.CliProvider;
import io.xpipe.app.ext.ExtensionException;
import io.xpipe.app.ext.ModuleLayerLoader;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.*;
import io.xpipe.app.platform.PlatformInit;
import io.xpipe.app.platform.PlatformState;
import io.xpipe.app.platform.PlatformThreadWatcher;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.CloseBehaviour;
import io.xpipe.app.prefs.CloseBehaviourDialog;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.*;

import javafx.application.Platform;

import lombok.Getter;
import lombok.SneakyThrows;

import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.Security;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

public abstract class AppOperationMode {

    public static final AppOperationMode BACKGROUND = new AppBaseMode();
    public static final AppOperationMode TRAY = new AppTrayMode();
    public static final AppOperationMode GUI = new AppGuiMode();
    private static final List<AppOperationMode> ALL = List.of(BACKGROUND, TRAY, GUI);
    private static final Object HALT_LOCK = new Object();

    @Getter
    private static boolean inStartup;

    @Getter
    private static boolean inShutdown;

    @Getter
    private static volatile boolean inShutdownHook;

    private static AppOperationMode CURRENT = null;

    public static AppOperationMode map(XPipeDaemonMode mode) {
        return switch (mode) {
            case BACKGROUND -> BACKGROUND;
            case TRAY -> TRAY;
            case GUI -> GUI;
        };
    }

    public static void externalShutdown() {
        // Set this even if a shutdown is already running.
        // The platform thread might be blocked by the external shutdown from now on,
        // e.g. when handling WM_ENDSESSION on Windows, so the running shutdown must not wait for it
        inShutdownHook = true;

        // If we used System.exit(), we don't want to do this
        if (isInShutdown()) {
            return;
        }

        TrackEvent.info("Received SIGTERM externally");
        shutdown(false);
    }

    // The default SecureRandom on Windows collects system entropy for its seeding, which is slow
    // The Windows-PRNG uses the OS random number generator instead
    // This has to happen before the first SecureRandom is created
    public static void preferWindowsPrng() {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            return;
        }

        var provider = Security.getProvider("SunMSCAPI");
        if (provider == null) {
            return;
        }

        Security.removeProvider(provider.getName());
        Security.insertProviderAt(provider, 1);
    }

    private static void setup(String[] args) {
        try {
            preferWindowsPrng();

            // Ugly, but we haven't initialized anything yet
            if (Boolean.getBoolean("io.xpipe.app.isDaemon")) {
                // Only for handling SIGTERM
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    externalShutdown();
                }));

                // Handle uncaught exceptions
                Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
                    // It seems like a few exceptions are thrown in the quantum renderer
                    // when in shutdown. We can ignore these
                    if (isInShutdown()
                            && Platform.isFxApplicationThread()
                            && ex instanceof NullPointerException) {
                        return;
                    }

                    // It seems like a few exceptions are thrown in the quantum renderer
                    // when the screen configuration changes
                    if (Platform.isFxApplicationThread()
                            && ex instanceof IllegalArgumentException
                            && ex.getStackTrace()[0].toString().contains("Rectangle2D")) {
                        return;
                    }

                    // Some random AWT errors are thrown sometimes
                    if (ex instanceof AWTError) {
                        return;
                    }

                    // There are some accessibility exceptions on macOS, nothing we can do about that
                    // See https://bugs.openjdk.org/browse/JDK-8235989
                    if (Platform.isFxApplicationThread()
                            && ex instanceof StringIndexOutOfBoundsException
                            && ex.getStackTrace() != null
                            && Arrays.toString(ex.getStackTrace()).contains("MacAccessible")) {
                        ErrorEventFactory.fromThrowable(ex).expected().omit().handle();
                        return;
                    }

                    // GTK can send drag events in an unexpected order, nothing we can do about that
                    // See https://bugs.openjdk.org/browse/JDK-8165749
                    if (Platform.isFxApplicationThread()
                            && ex.getStackTrace() != null
                            && ex.getStackTrace().length > 0) {
                        var top = ex.getStackTrace()[0];
                        var dropTargetError = ex.getClass() == RuntimeException.class
                                && top.getClassName().equals("javafx.scene.Scene$DropTargetListener");
                        var glassDragError = ex instanceof NullPointerException
                                && top.getClassName().equals("com.sun.glass.ui.View")
                                && top.getMethodName().startsWith("notifyDrag");
                        if (dropTargetError || glassDragError) {
                            ErrorEventFactory.fromThrowable(ex).expected().omit().handle();
                            return;
                        }
                    }

                    // Handle any startup uncaught errors
                    if (isInStartup() && thread.threadId() == 1) {
                        ex.printStackTrace();
                        halt(1);
                    }

                    // There are weird NPEs on macOS shutdowns without a stack trace
                    if (isInShutdown() && (ex.getStackTrace() == null || ex.getStackTrace().length == 0) && OsType.ofLocal() == OsType.MACOS) {
                        return;
                    }

                    if (ex instanceof OutOfMemoryError) {
                        ex.printStackTrace();
                        halt(1);
                    }

                    ErrorEventFactory.fromThrowable(ex).unhandled(true).build().handle();
                });
            }

            // This is very important on Windows to not get into encoding issues
            if (OsType.ofLocal() == OsType.WINDOWS) {
                var con = System.console();
                // If a program does not have console attached, it can't determine the code page
                // This happens if the program is run non-interactively, e.g.
                // $Script="$(& 'C:\Program Files\XPipe\xpipe.exe' terminal-launch --port ? --request ?)"
                // If the output of this command contains special characters, the stdout will print in the system default encoding
                // However, all non-interactive usages like this are done in an environment
                // where XPipe or another environment sets the code page to UTF8
                // Therefore, we have to override the stdout encoding if we don't have a console
                if (con == null) {
                    var outField = FilterOutputStream.class.getDeclaredField("out");
                    outField.setAccessible(true);

                    // The original raw out stream is a private class
                    // designed to unblock carrier threads
                    // We want to keep this to retain all functionality
                    // The streams can be replaced by a different layout, e.g. when running in a Gradle test worker
                    if (outField.get(System.out) instanceof BufferedOutputStream printStreamOut
                            && outField.get(printStreamOut) instanceof FileOutputStream fdout) {
                        var newStdout =
                                new PrintStream(new BufferedOutputStream(fdout, 128), true, StandardCharsets.UTF_8);
                        System.setProperty("stdout.encoding", "UTF-8");
                        System.setOut(newStdout);
                    }

                    // The original raw err stream is a private class
                    // designed to unblock carrier threads
                    // We want to keep this to retain all functionality
                    if (outField.get(System.err) instanceof BufferedOutputStream printStreamErr
                            && outField.get(printStreamErr) instanceof FileOutputStream fderr) {
                        var newStderr =
                                new PrintStream(new BufferedOutputStream(fderr, 128), true, StandardCharsets.UTF_8);
                        System.setProperty("stderr.encoding", "UTF-8");
                        System.setErr(newStderr);
                    }

                    // The stdin is a raw stream
                    System.setProperty("stdin.encoding", "UTF-8");
                }
            }

            AppProperties.init(args);

            // Only initialize what is needed as the elevated process must not work with user-writable locations
            if (AppProperties.get().getRunMode() == AppRunMode.ELEVATED_EXEC) {
                ModuleLayerLoader.loadAll(ModuleLayer.boot(), throwable -> throwable.printStackTrace());
                ElevatedExecClient.runLoop();
                halt(0);
                return;
            }

            if (AppProperties.get().getRunMode().isCli()) {
                ModuleLayerLoader.loadAll(ModuleLayer.boot(), throwable -> throwable.printStackTrace());
                var cli = CliProvider.get();
                if (cli == null) {
                    throw ExtensionException.corrupt("Missing cli module");
                }
                if (AppProperties.get().getRunMode().isAotTrain()) {
                    try {
                        BeaconClientAotTrain.run();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    halt(0);
                    return;
                }
                var r = cli.execute(
                        AppProperties.get().getArguments().getRawArgs().toArray(String[]::new));
                halt(r);
                return;
            }

            TrackEvent.info("Initial setup");
            AppMainWindow.loadingText("initializingApp");
            GlobalTimer.init();
            LocalFileTracker.init();
            PlatformThreadWatcher.init();
            AppLogs.init();
            // Start early to load in parallel
            PlatformInit.preload();
            AppDebugModeCheck.printIfNeeded();
            AppProperties.get().logArguments();
            AppDistributionType.init();
            AppExtensionManager.init();
            AppI18n.init();
            AppPrefs.initLocal();

            AppInstance.init();
            // Initialize early to load in parallel
            PlatformInit.init(false);
            ThreadHelper.runAsync(() -> {
                PlatformInit.init(true);
                AppMainWindow.init(getStartupMode() == XPipeDaemonMode.GUI);
                AppSizeBreakpoints.init();
            });
            TrackEvent.info("Finished initial setup");
        } catch (Throwable ex) {
            ErrorEventFactory.fromThrowable(ex).term().handle();
        }
    }

    public static XPipeDaemonMode getStartupMode() {
        var event = TrackEvent.withInfo("Startup mode determined");

        if (AppProperties.get().getRunMode().isUnattended()) {
            event.tag("mode", "background").tag("reason", "unattended").handle();
            return XPipeDaemonMode.BACKGROUND;
        }

        if (AppMainWindow.get() != null && AppMainWindow.get().getStage().isShowing()) {
            event.tag("mode", "gui").tag("reason", "windowShowing").handle();
            return XPipeDaemonMode.GUI;
        }

        var prop = AppProperties.get().getExplicitMode();
        if (prop != null) {
            return checkTraySupport(prop, event.tag("reason", "modePropertyPassed"));
        }

        if (AppPrefs.get() != null) {
            var pref = AppPrefs.get().startupBehaviour().getValue().getMode();
            return checkTraySupport(pref, event.tag("reason", "prefSetting"));
        }

        event.tag("mode", "gui").tag("reason", "fallback").handle();
        return XPipeDaemonMode.GUI;
    }

    private static XPipeDaemonMode checkTraySupport(XPipeDaemonMode mode, TrackEvent.TrackEventBuilder event) {
        // The tray can become unavailable after it was chosen, e.g. when started before the taskbar is ready.
        // Fall back to the GUI so the user is not left without any window or tray icon
        if (mode == XPipeDaemonMode.TRAY && !TRAY.isSupported()) {
            event.tag("mode", "gui").tag("trayUnsupported", true).handle();
            return XPipeDaemonMode.GUI;
        }

        event.tag("mode", mode.getDisplayName()).handle();
        return mode;
    }

    public static void init(String[] args) {
        inStartup = true;
        setup(args);

        try {
            if (AppProperties.get().getRunMode().isAotTrain()) {
                switchToSyncOrThrow(BACKGROUND);
                inStartup = false;
                AppAotTrain.runTrainingMode();
                shutdown(false);
                return;
            }

            if (AppProperties.get().getRunMode() == AppRunMode.HEAP_ANALYSIS) {
                switchToSyncOrThrow(BACKGROUND);
                inStartup = false;
                AppHeapAnalysis.run();
                shutdown(false);
                return;
            }

            var startupMode = getStartupMode();
            switchToSyncOrThrow(map(startupMode));
            // Only a full GC returns the heap that was expanded during startup. It is the cheapest here, before the UI is built
            System.gc();
            inStartup = false;
            AppOpenArguments.init();
            AppMainWindow.postInit();
            ProcModuleProvider.get().postInitWebtopSetup();
        } catch (Throwable ex) {
            ErrorEventFactory.fromThrowable(ex).term().handle();
        }
    }

    public static void switchToAsync(AppOperationMode newMode) {
        ThreadHelper.createPlatformThread("mode switcher", false, () -> {
                    switchToSyncIfPossible(newMode);
                })
                .start();
    }

    public static void switchToSyncOrThrow(AppOperationMode newMode) throws Throwable {
        TrackEvent.info("Attempting to switch mode to " + newMode.getId());

        if (!newMode.isSupported()) {
            throw PlatformState.getLastError() != null
                    ? PlatformState.getLastError()
                    : new IllegalStateException("Unsupported operation mode: " + newMode.getId());
        }

        set(newMode);
    }

    public static boolean switchToSyncIfPossible(AppOperationMode newMode) {
        TrackEvent.info("Attempting to switch mode to " + newMode.getId());

        if (newMode.equals(TRAY) && !TRAY.isSupported()) {
            TrackEvent.info("Tray is not available, using base instead");
            set(BACKGROUND);
            return false;
        }

        if (newMode.equals(GUI) && !GUI.isSupported()) {
            TrackEvent.info("Gui is not available, using base instead");
            set(BACKGROUND);
            return false;
        }

        set(newMode);
        return true;
    }

    public static List<AppOperationMode> getAll() {
        return ALL;
    }

    public static void executeAfterShutdown(FailableRunnable<Exception> r) {
        Runnable exec = () -> {
            if (inShutdown) {
                return;
            }

            try {
                if (!isInStartup()) {
                    inShutdown = true;
                    if (CURRENT != null) {
                        CURRENT.finalTeardown();
                    }
                    CURRENT = null;
                }

                // Restart local shell
                LocalShell.init();
                r.run();
            } catch (Throwable ex) {
                ErrorEventFactory.fromThrowable(ex).handle();
                halt(1);
            }

            // In case we perform any operations such as opening a terminal
            // give it some time to open while this process is still alive
            // Otherwise it might quit because the parent process is dead already
            ThreadHelper.sleep(500);
            halt(0);
        };

        // Creates separate non daemon thread to force execution after shutdown even if current thread is a daemon
        var t = new Thread(exec);
        t.setDaemon(false);
        t.start();
    }

    public static void halt(int code) {
        synchronized (HALT_LOCK) {
            AppLogs.teardown();
            Runtime.getRuntime().halt(code);
        }
    }

    public static void onWindowClose() {
        CloseBehaviour action;
        if (AppPrefs.get() != null && !isInStartup() && !isInShutdown()) {
            var behaviour = CloseBehaviourDialog.queryBehaviour();
            if (behaviour.isEmpty()) {
                return;
            }
            action = behaviour.get();
        } else {
            action = CloseBehaviour.QUIT;
        }
        ThreadHelper.runAsync(() -> {
            action.run();
        });
    }

    @SneakyThrows
    public static void shutdown(boolean hasError) {
        if (isInStartup()) {
            TrackEvent.info("Received shutdown request while in startup. Halting ...");
            halt(1);
        }

        // A repeated close request is intended as a force quit, even if a save or sync is still running
        if (isInShutdown()) {
            TrackEvent.info("Received shutdown request while in shutdown. Halting ...");
            halt(1);
        }

        TrackEvent.info("Starting shutdown ...");

        synchronized (AppOperationMode.class) {
            if (inShutdown) {
                return;
            }

            inShutdown = true;
        }

        // Keep a non-daemon thread running
        var thread = ThreadHelper.createPlatformThread("shutdown", false, () -> {
            try {
                if (CURRENT != null) {
                    CURRENT.finalTeardown();
                }
                CURRENT = null;
                if (AppProperties.get().getRunMode() == AppRunMode.HEAP_ANALYSIS) {
                    AppHeapAnalysis.runAfterShutdown();
                }
            } catch (Throwable t) {
                ErrorEventFactory.fromThrowable(t).term().handle();
                halt(1);
            }

            halt(hasError ? 1 : 0);
        });
        thread.start();

        // Use a timer to always exit after some time in case we get stuck
        var limit = !hasError
                        && !AppProperties.get().isDevelopmentEnvironment()
                        && AppProperties.get().getRunMode() != AppRunMode.HEAP_ANALYSIS
                ? 25000
                : Integer.MAX_VALUE;
        var exited = thread.join(Duration.ofMillis(limit));
        if (!exited) {
            TrackEvent.info("Shutdown took too long. Halting ...");
            halt(1);
        }
    }

    private static synchronized void set(AppOperationMode newMode) {
        if (inShutdown) {
            return;
        }

        if (CURRENT == null && newMode == null) {
            return;
        }

        if (CURRENT != null && CURRENT.equals(newMode)) {
            return;
        }

        try {
            if (newMode == null) {
                shutdown(false);
                return;
            }

            if (CURRENT != null && CURRENT != BACKGROUND) {
                CURRENT.onSwitchFrom();
            }

            BACKGROUND.onSwitchTo();
            if (newMode != GUI
                    && AppMainWindow.get() != null
                    && AppMainWindow.get().getStage().isShowing()) {
                GUI.onSwitchTo();
                newMode = GUI;
            } else {
                newMode.onSwitchTo();
            }
            CURRENT = newMode;
        } catch (Throwable ex) {
            ErrorEventFactory.fromThrowable(ex).terminal(true).build().handle();
        }
    }

    public static AppOperationMode get() {
        return CURRENT;
    }

    public abstract boolean isSupported();

    public abstract String getId();

    public abstract void onSwitchTo() throws Throwable;

    public abstract void onSwitchFrom();

    public abstract void finalTeardown() throws Throwable;

    public ErrorHandler getErrorHandler() {
        return new SyncErrorHandler(new GuiErrorHandler());
    }
}
