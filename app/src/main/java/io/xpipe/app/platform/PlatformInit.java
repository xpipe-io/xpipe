package io.xpipe.app.platform;

import io.xpipe.app.core.*;
import io.xpipe.app.core.check.AppAndroidLinuxTerminalCheck;
import io.xpipe.app.core.check.AppGpuCheck;
import io.xpipe.app.core.window.AppModifiedStage;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.webtop.WebtopDisplayScale;

import javafx.application.Application;
import javafx.application.Platform;

import lombok.Getter;
import lombok.SneakyThrows;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

public class PlatformInit {

    private static final CountDownLatch latch = new CountDownLatch(2);
    private static Thread loadingThread;

    @Getter
    private static Throwable error;

    public static boolean isLoadingThread() {
        return Thread.currentThread() == loadingThread || (loadingThread != null && Platform.isFxApplicationThread());
    }

    @SneakyThrows
    public static synchronized void init(boolean wait) {
        // Already finished
        if (latch.getCount() == 0) {
            if (error != null) {
                throw error;
            }

            return;
        }

        // Another thread is loading
        if (latch.getCount() == 1) {
            if (Thread.currentThread() == loadingThread) {
                return;
            }

            if (wait) {
                latch.await();
            }

            if (error != null) {
                throw error;
            }

            return;
        }

        if (latch.getCount() == 2) {
            latch.countDown();
        }

        ThreadHelper.runAsync(() -> {
            loadingThread = Thread.currentThread();
            initSync();
            loadingThread = null;
        });
        if (wait) {
            latch.await();
            if (error != null) {
                throw error;
            }
        }
    }

    private static boolean isSkipped() {
        return AppProperties.get().getRunMode().isUnattended() && OsType.ofLocal() == OsType.LINUX;
    }

    public static void preload() {
        if (isSkipped()) {
            return;
        }

        PlatformAwtInit.initAsync();
    }

    private static void initSync() {
        if (isSkipped()) {
            latch.countDown();
            return;
        }

        try {
            TrackEvent.info("Platform init started");
            AppModifiedStage.init();
            // Has to be done before the platform is initialized as the scale is applied on startup
            WebtopDisplayScale.init();
            PlatformState.initPlatformOrThrow();
            AppAndroidLinuxTerminalCheck.check();
            AppGpuCheck.check();
            AppFont.init();
            PlatformThread.runLaterIfNeededBlocking(() -> {
                AppDisplayScale.init();
                AppStyle.init();
                AppThemeHandler.init();
            });
            AppI18n.init();
            AppDesktopIntegration.init();
            GlobalClipboard.init();

            // Must not be called on platform thread
            // This will not finish until the platform exits, so we use a platform thread to not lose a virtual one
            var launchError = new AtomicReference<Throwable>();
            ThreadHelper.createPlatformThread("app-wait", false, () -> {
                        try {
                            Application.launch(App.class);
                        } catch (Throwable t) {
                            launchError.set(t);
                        }
                    })
                    .start();
            while (App.getApp() == null) {
                if (launchError.get() != null) {
                    throw launchError.get();
                }

                ThreadHelper.sleep(10);
            }
            NativeBridge.init();
            TrackEvent.info("Platform init finished");
            latch.countDown();
        } catch (Throwable t) {
            error = t;
            latch.countDown();
        }
    }
}
