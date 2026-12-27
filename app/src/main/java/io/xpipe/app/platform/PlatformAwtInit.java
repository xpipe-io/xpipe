package io.xpipe.app.platform;

import io.xpipe.app.util.ThreadHelper;

import java.awt.*;

public class PlatformAwtInit {

    private static Thread thread;
    private static volatile Throwable error;

    public static synchronized void initAsync() {
        if (thread != null) {
            return;
        }

        thread = ThreadHelper.createPlatformThread("awt init", true, () -> {
            try {
                GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
            } catch (Throwable t) {
                error = t;
            }
        });
        thread.start();
    }

    public static void initOrThrow() throws Throwable {
        initAsync();
        thread.join();
        if (error != null) {
            throw error;
        }
    }
}
