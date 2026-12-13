package io.xpipe.app.platform;

import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppRestart;
import io.xpipe.app.core.check.AppSystemFontCheck;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import javafx.application.Platform;
import javafx.scene.text.Font;

import lombok.Getter;
import lombok.Setter;
import lombok.SneakyThrows;

import java.awt.*;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

public enum PlatformState {
    NOT_INITIALIZED,
    RUNNING,
    EXITED;

    @Getter
    @Setter
    private static volatile PlatformState current = PlatformState.NOT_INITIALIZED;

    private static Throwable lastError;
    private static final AtomicBoolean restartQueued = new AtomicBoolean();

    public static Throwable getLastError() {
        return lastError;
    }

    public static void teardown() {
        if (current != RUNNING) {
            return;
        }

        setCurrent(PlatformState.EXITED);

        // Give other threads, e.g. windows shutdown hook time to properly signal exit state
        ThreadHelper.sleep(100);

        Platform.exit();
    }

    public static void initPlatformOrThrow() throws Throwable {
        if (current == NOT_INITIALIZED) {
            PlatformState.initPlatform();
        }
        if (lastError != null) {
            throw getLastError();
        }
    }

    private static String getErrorMessage(String message) {
        var header = message != null ? message + "\n\n" : "Failed to load graphics support\n\n";
        var msg =
                header + "Please note that XPipe is a desktop application that should be run on your local workstation."
                        + " It is able to provide the full functionality for all integrations via remote server connections, e.g. via SSH."
                        + " You don't have to install XPipe on any system like a server, a WSL distribution, a hypervisor, etc.,"
                        + " to have full access to that system, a shell connection to it is enough for XPipe to work from your local machine.";
        return msg;
    }

    public static void handleStderrMessage(String msg) {
        if (restartQueued.get()) {
            return;
        }

        // Quantum pipeline graphics driver issues are swallowed and only logged to stderr
        // We can still detect them by looking for them in the stderr output
        var l = List.of(
                "java.lang.InternalError: Error loading stock shader",
                "java.lang.RuntimeException: Error creating vertex shader",
                "java.lang.RuntimeException: Error creating fragment shader",
                "java.lang.RuntimeException: Error creating shader program");
        if (AppPrefs.get() != null
                && AppPrefs.get().canSaveLocal()
                && !AppPrefs.get().disableHardwareAcceleration().get()
                && l.stream().anyMatch(msg::contains)
                && restartQueued.compareAndSet(false, true)) {
            AppCache.update("hardwareAccelerationDisabled", true);
            // Delay this to guarantee that the application starts up as much as possible
            // This is to ensure that any initialization on initial startup is run
            // It will get stuck at the first dialog if the graphics pipeline does not work
            GlobalTimer.delay(
                    () -> {
                        teardown();
                        AppPrefs.get().disableHardwareAcceleration().set(true);
                        AppPrefs.get().save();
                        AppRestart.restart();
                    },
                    Duration.ofSeconds(5));
        }
    }

    private static void initPlatform() {
        if (current == EXITED) {
            lastError = new IllegalStateException("Platform has already exited");
            return;
        }

        if (current == RUNNING) {
            return;
        }

        try {
            // Weird fix to ensure that macOS quit operation works while in tray.
            // Maybe related to https://bugs.openjdk.org/browse/JDK-8318129 as it prints the same error if not called
            GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();

            // Catch more than just the headless exception in case the graphics environment initialization completely
            // fails
            // LinkageError happens when the awt library is blocked, e.g. by Windows application control
        } catch (HeadlessException | AWTError | LinkageError e) {
            var msg = getErrorMessage(e.getMessage());
            PlatformState.setCurrent(PlatformState.EXITED);
            lastError = new UnsupportedOperationException(msg, e);
            ErrorEventFactory.expected(e);
            ErrorEventFactory.expected(lastError);
            return;
        } catch (Throwable t) {
            PlatformState.setCurrent(PlatformState.EXITED);
            lastError = t;
            return;
        }

        // Check if we have no fonts and set properties to load bundled ones
        AppSystemFontCheck.init();

        var s = AppDisplayScale.getConfiguredUiScale();
        if (s != null) {
            var i = Math.clamp(s, 25, 300);
            var value = i + "%";
            switch (OsType.ofLocal()) {
                case OsType.Linux ignored -> {
                    System.setProperty("glass.gtk.uiScale", value);
                }
                case OsType.Windows ignored -> {
                    System.setProperty("glass.win.uiScale", value);
                }
                default -> {}
            }
        }

        // This issue is now fixed in 27-ea+4
        // The bellsoft JavaFX build for ARM does not contain the fix yet
        if (OsType.ofLocal() == OsType.WINDOWS
                && !AppProperties.get().getArch().equals("x86_64")
                && System.getProperty("prism.forceUploadingPainter") == null) {
            // This is primarily intended to fix Windows unified stage transparency issues
            // (https://bugs.openjdk.org/browse/JDK-8329382)
            // But apparently it can also occur without a custom stage on Windows
            System.setProperty("prism.forceUploadingPainter", "true");
        }

        // Assume that someone who has set this env variable wants to use the software renderer
        var overrideDisableHardwareAcceleration =
                OsType.ofLocal() == OsType.LINUX && "1".equals(System.getenv("LIBGL_ALWAYS_SOFTWARE"));
        if (overrideDisableHardwareAcceleration
                || (AppPrefs.get() != null
                        && AppPrefs.get().disableHardwareAcceleration().get())) {
            System.setProperty("prism.order", "sw");
        }

        try {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.setImplicitExit(false);
            Platform.startup(() -> {
                latch.countDown();
            });
            try {
                latch.await();
                PlatformState.setCurrent(PlatformState.RUNNING);
            } catch (InterruptedException e) {
                lastError = e;
                return;
            }
        } catch (Throwable t) {
            // Check if we already exited
            if ("Platform.exit has been called".equals(t.getMessage())) {
                PlatformState.setCurrent(PlatformState.EXITED);
                lastError = t;
                return;
            } else if ("Toolkit already initialized".equals(t.getMessage())) {
                PlatformState.setCurrent(PlatformState.RUNNING);
            } else {
                // Platform initialization has failed in this case
                var msg = getErrorMessage(t.getMessage());
                var ex = new UnsupportedOperationException(msg, t);
                ErrorEventFactory.expected(t);
                ErrorEventFactory.expected(ex);
                PlatformState.setCurrent(PlatformState.EXITED);
                lastError = ex;
                return;
            }
        }

        // We use our own shutdown hook
        disableToolkitShutdownHook();

        try {
            // This can fail if the found system fonts can somehow not be loaded
            Font.getDefault();
        } catch (Throwable e) {
            var ex = new IllegalStateException("Unable to load fonts. Do you have a valid font package installed?", e);
            ErrorEventFactory.expected(e);
            ErrorEventFactory.expected(ex);
            lastError = ex;
            PlatformState.setCurrent(PlatformState.EXITED);
            return;
        }
    }

    @SneakyThrows
    private static void disableToolkitShutdownHook() {
        var tkClass = Class.forName(
                ModuleLayer.boot().findModule("javafx.graphics").orElseThrow(), "com.sun.javafx.tk.Toolkit");
        var getToolkitMethod = tkClass.getDeclaredMethod("getToolkit");
        getToolkitMethod.setAccessible(true);
        var tk = getToolkitMethod.invoke(null);
        var shutdownHookField = tk.getClass().getDeclaredField("shutdownHook");
        shutdownHookField.setAccessible(true);
        var thread = (Thread) shutdownHookField.get(tk);
        Runtime.getRuntime().removeShutdownHook(thread);
    }
}
