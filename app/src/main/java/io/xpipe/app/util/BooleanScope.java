package io.xpipe.app.util;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;

public class BooleanScope implements AutoCloseable {

    private final BooleanProperty prop;
    private boolean wait;

    public BooleanScope(BooleanProperty prop) {
        this.prop = prop;
    }

    public static BooleanScope noop() {
        return new BooleanScope(new SimpleBooleanProperty());
    }

    // For properties that are also used by scopes, but can't be changed with one
    public static void set(BooleanProperty prop, boolean value) {
        synchronized (prop) {
            prop.setValue(value);
        }
    }

    public static <E extends Throwable> void executeExclusive(BooleanProperty prop, FailableRunnable<E> r) throws E {
        try (var ignored = new BooleanScope(prop).exclusive().start()) {
            r.run();
        }
    }

    public boolean get() {
        return prop.get();
    }

    public BooleanScope exclusive() {
        this.wait = true;
        return this;
    }

    // Every caller creates its own scope, so the property is the lock. Concurrent changes corrupt its listener list
    public BooleanScope start() {
        while (true) {
            synchronized (prop) {
                if (!wait || !prop.get()) {
                    prop.setValue(true);
                    return this;
                }
            }
            ThreadHelper.sleep(50);
        }
    }

    @Override
    public void close() {
        synchronized (prop) {
            prop.setValue(false);
        }
    }
}
