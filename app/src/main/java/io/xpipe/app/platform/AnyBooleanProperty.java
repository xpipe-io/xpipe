package io.xpipe.app.platform;

import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;

import java.util.HashSet;
import java.util.Set;

/** Is true while any of the added values is true. In contrast to a binding, the values can be changed at any time. */
public class AnyBooleanProperty extends GlobalBooleanProperty {

    private final Set<ObservableValue<? extends Boolean>> active = new HashSet<>();
    private final ChangeListener<Boolean> listener = (observable, oldValue, newValue) -> update(observable);

    public void add(ObservableValue<Boolean> value) {
        value.addListener(listener);
        update(value);
    }

    public void remove(ObservableValue<Boolean> value) {
        // Remove the listener first, otherwise a concurrent change could mark the value as active again
        value.removeListener(listener);
        synchronized (this) {
            active.remove(value);
            set(!active.isEmpty());
        }
    }

    private synchronized void update(ObservableValue<? extends Boolean> value) {
        if (value.getValue()) {
            active.add(value);
        } else {
            active.remove(value);
        }
        set(!active.isEmpty());
    }
}
