package io.xpipe.app.platform;

import io.xpipe.app.util.ThreadHelper;

import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class GlobalClipboard {

    // A listener returns false once it should be removed
    private static final List<Predicate<Clipboard>> clipboardListeners = new ArrayList<>();

    public static synchronized void addListener(Consumer<Clipboard> listener) {
        clipboardListeners.add(clipboard -> {
            listener.accept(clipboard);
            return true;
        });
    }

    public static synchronized <V> void addWeakListener(V ref, BiConsumer<V, Clipboard> listener) {
        var weakRef = new WeakReference<>(ref);
        clipboardListeners.add(clipboard -> {
            var v = weakRef.get();
            if (v == null) {
                return false;
            }

            listener.accept(v, clipboard);
            return true;
        });
    }

    public static void init() {
        // Only access from one thread to fix https://bugs.openjdk.org/browse/JDK-8332271
        Toolkit.getDefaultToolkit().getSystemClipboard().addFlavorListener(e -> {
            // Fix clipboard open issues: https://stackoverflow.com/a/51797746
            ThreadHelper.sleep(20);

            var cp = (Clipboard) e.getSource();
            ThreadHelper.runFailableAsync(() -> {
                synchronized (GlobalClipboard.class) {
                    clipboardListeners.removeIf(l -> !l.test(cp));
                }
            });
        });
    }
}
