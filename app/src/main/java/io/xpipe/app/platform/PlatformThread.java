package io.xpipe.app.platform;

import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.beans.WeakListener;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;

import lombok.NonNull;
import lombok.Value;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@SuppressWarnings("unchecked")
public class PlatformThread {

    public static <T> ObservableValue<T> sync(ObservableValue<T> ov) {
        Objects.requireNonNull(ov);
        ObservableValue<T> obs = new ObservableValue<>() {

            private final Map<ChangeListener<? super T>, ChangeListener<? super T>> changeListenerMap = new HashMap<>();
            private final Map<InvalidationListener, InvalidationListener> invListenerMap = new HashMap<>();

            @Override
            public synchronized void addListener(ChangeListener<? super T> listener) {
                ChangeListener<? super T> l = new SyncChangeListener<>(listener);

                changeListenerMap.put(listener, l);
                ov.addListener(l);
            }

            @Override
            public synchronized void removeListener(ChangeListener<? super T> listener) {
                var r = changeListenerMap.remove(listener);
                if (r != null) {
                    ov.removeListener(r);
                }
            }

            @Override
            public T getValue() {
                return ov.getValue();
            }

            @Override
            public synchronized void addListener(InvalidationListener listener) {
                InvalidationListener l = new SyncInvalidationListener(listener);

                invListenerMap.put(listener, l);
                ov.addListener(l);
            }

            @Override
            public synchronized void removeListener(InvalidationListener listener) {
                var r = invListenerMap.remove(listener);
                if (r != null) {
                    ov.removeListener(r);
                }
            }
        };
        return obs;
    }

    public static <T> ObservableList<T> sync(ObservableList<T> ol) {
        Objects.requireNonNull(ol);
        ObservableList<T> obs = new ObservableList<>() {

            private final Map<ListChangeListener<? super T>, ListChangeListener<? super T>> listChangeListenerMap =
                    new HashMap<>();
            private final Map<InvalidationListener, InvalidationListener> invListenerMap = new HashMap<>();

            @Override
            public synchronized void addListener(ListChangeListener<? super T> listener) {
                ListChangeListener<? super T> l = new SyncListChangeListener<>(ol, listener);

                listChangeListenerMap.put(listener, l);
                ol.addListener(l);
            }

            @Override
            public synchronized void removeListener(ListChangeListener<? super T> listener) {
                var r = listChangeListenerMap.remove(listener);
                if (r != null) {
                    ol.removeListener(r);
                }
            }

            @Override
            public boolean addAll(T... elements) {
                return ol.addAll(elements);
            }

            @Override
            public boolean setAll(T... elements) {
                return ol.setAll(elements);
            }

            @Override
            public boolean setAll(Collection<? extends T> col) {
                return ol.setAll(col);
            }

            @Override
            public boolean removeAll(T... elements) {
                return ol.removeAll(elements);
            }

            @Override
            public boolean retainAll(T... elements) {
                return ol.retainAll(elements);
            }

            @Override
            public void remove(int from, int to) {
                ol.remove(from, to);
            }

            @Override
            public int size() {
                return ol.size();
            }

            @Override
            public boolean isEmpty() {
                return ol.isEmpty();
            }

            @Override
            public boolean contains(Object o) {
                return ol.contains(o);
            }

            @Override
            public @NonNull Iterator<T> iterator() {
                return ol.iterator();
            }

            @Override
            public Object @NonNull [] toArray() {
                return ol.toArray();
            }

            @Override
            public <T1> T1 @NonNull [] toArray(T1 @NonNull [] a) {
                return ol.toArray(a);
            }

            @Override
            public boolean add(T t) {
                return ol.add(t);
            }

            @Override
            public boolean remove(Object o) {
                return ol.remove(o);
            }

            @Override
            public boolean containsAll(@NonNull Collection<?> c) {
                return ol.containsAll(c);
            }

            @Override
            public boolean addAll(@NonNull Collection<? extends T> c) {
                return ol.addAll(c);
            }

            @Override
            public boolean addAll(int index, @NonNull Collection<? extends T> c) {
                return ol.addAll(index, c);
            }

            @Override
            public boolean removeAll(@NonNull Collection<?> c) {
                return ol.removeAll(c);
            }

            @Override
            public boolean retainAll(@NonNull Collection<?> c) {
                return ol.retainAll(c);
            }

            @Override
            public void clear() {
                ol.clear();
            }

            @Override
            public T get(int index) {
                return ol.get(index);
            }

            @Override
            public T set(int index, T element) {
                return ol.set(index, element);
            }

            @Override
            public void add(int index, T element) {
                ol.add(index, element);
            }

            @Override
            public T remove(int index) {
                return ol.remove(index);
            }

            @Override
            public int indexOf(Object o) {
                return ol.indexOf(o);
            }

            @Override
            public int lastIndexOf(Object o) {
                return ol.lastIndexOf(o);
            }

            @Override
            public @NonNull ListIterator<T> listIterator() {
                return ol.listIterator();
            }

            @Override
            public @NonNull ListIterator<T> listIterator(int index) {
                return ol.listIterator(index);
            }

            @Override
            public @NonNull List<T> subList(int fromIndex, int toIndex) {
                return ol.subList(fromIndex, toIndex);
            }

            @Override
            public synchronized void addListener(InvalidationListener listener) {
                InvalidationListener l = new SyncInvalidationListener(listener);

                invListenerMap.put(listener, l);
                ol.addListener(l);
            }

            @Override
            public synchronized void removeListener(InvalidationListener listener) {
                var r = invListenerMap.remove(listener);
                if (r != null) {
                    ol.removeListener(r);
                }
            }
        };
        return obs;
    }

    private static boolean wasGarbageCollected(Object listener) {
        return listener instanceof WeakListener w && w.wasGarbageCollected();
    }

    @Value
    private static class SyncChangeListener<T> implements ChangeListener<T>, WeakListener {

        ChangeListener<? super T> listener;

        @Override
        public void changed(ObservableValue<? extends T> observable, T oldValue, T newValue) {
            if (wasGarbageCollected()) {
                observable.removeListener(this);
                return;
            }

            runLaterIfNeeded(() -> listener.changed(observable, oldValue, newValue));
        }

        @Override
        public boolean wasGarbageCollected() {
            return PlatformThread.wasGarbageCollected(listener);
        }
    }

    @Value
    private static class SyncInvalidationListener implements InvalidationListener, WeakListener {

        InvalidationListener listener;

        @Override
        public void invalidated(Observable observable) {
            if (wasGarbageCollected()) {
                observable.removeListener(this);
                return;
            }

            runLaterIfNeeded(() -> listener.invalidated(observable));
        }

        @Override
        public boolean wasGarbageCollected() {
            return PlatformThread.wasGarbageCollected(listener);
        }
    }

    @Value
    private static class SyncListChangeListener<T> implements ListChangeListener<T>, WeakListener {

        ObservableList<T> source;
        ListChangeListener<? super T> listener;

        @Override
        public void onChanged(Change<? extends T> c) {
            if (wasGarbageCollected()) {
                source.removeListener(this);
                return;
            }

            if (Platform.isFxApplicationThread()) {
                runLaterIfNeeded(() -> listener.onChanged(c));
                return;
            }

            // A change is only valid during the callback, so capture its state before deferring it
            var snapshot = SnapshotChange.of(c);
            runLaterIfNeeded(() -> listener.onChanged(snapshot));
        }

        @Override
        public boolean wasGarbageCollected() {
            return PlatformThread.wasGarbageCollected(listener);
        }
    }

    private static final class SnapshotChange<T> extends ListChangeListener.Change<T> {

        @Value
        private static class Part<T> {
            int from;
            int to;
            List<T> removed;
            int[] permutation;
            boolean updated;
        }

        private final List<Part<T>> parts;
        private int cursor = -1;

        private SnapshotChange(ObservableList<T> list, List<Part<T>> parts) {
            super(list);
            this.parts = parts;
        }

        static <T> SnapshotChange<T> of(ListChangeListener.Change<? extends T> c) {
            var parts = new ArrayList<Part<T>>();
            c.reset();
            while (c.next()) {
                var permutation = new int[0];
                if (c.wasPermutated()) {
                    permutation = new int[c.getTo() - c.getFrom()];
                    for (int i = c.getFrom(); i < c.getTo(); i++) {
                        permutation[i - c.getFrom()] = c.getPermutation(i);
                    }
                }
                parts.add(new Part<>(
                        c.getFrom(),
                        c.getTo(),
                        List.copyOf(c.getRemoved()),
                        permutation,
                        c.wasUpdated()));
            }
            c.reset();
            var list = FXCollections.unmodifiableObservableList(
                    FXCollections.observableArrayList(new ArrayList<T>(c.getList())));
            return new SnapshotChange<>(list, parts);
        }

        private Part<T> current() {
            if (cursor < 0 || cursor >= parts.size()) {
                throw new IllegalStateException("Invalid Change state: next() must be called before inspecting the Change.");
            }
            return parts.get(cursor);
        }

        @Override
        public boolean next() {
            if (cursor + 1 >= parts.size()) {
                return false;
            }
            cursor++;
            return true;
        }

        @Override
        public void reset() {
            cursor = -1;
        }

        @Override
        public int getFrom() {
            return current().getFrom();
        }

        @Override
        public int getTo() {
            return current().getTo();
        }

        @Override
        public List<T> getRemoved() {
            return current().getRemoved();
        }

        @Override
        protected int[] getPermutation() {
            return current().getPermutation();
        }

        @Override
        public boolean wasUpdated() {
            return current().isUpdated();
        }
    }

    public static boolean canRunPlatform() {
        if (PlatformState.getCurrent() != PlatformState.RUNNING) {
            return false;
        }

        // Some other components might already be disposed
        if (AppOperationMode.isInShutdownHook()) {
            return false;
        }

        return true;
    }

    public static void enterNestedEventLoop(Object key) {
        if (!Platform.canStartNestedEventLoop()) {
            return;
        }

        try {
            Platform.enterNestedEventLoop(key);
        } catch (IllegalStateException ex) {
            // We might be in an animation or layout call
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
        }
    }

    public static void exitNestedEventLoop(Object key) {
        try {
            Platform.exitNestedEventLoop(key, null);
        } catch (IllegalArgumentException ex) {
            // The event loop might have died somehow
            // Or we passed an invalid key
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
        }
    }

    public static void runNestedLoopIteration() {
        if (!Platform.canStartNestedEventLoop()) {
            return;
        }

        var key = new Object();
        Platform.runLater(() -> {
            exitNestedEventLoop(key);
        });
        enterNestedEventLoop(key);
    }

    public static void runLaterIfNeeded(Runnable r) {
        if (!canRunPlatform()) {
            return;
        }

        Runnable catcher = () -> {
            try {
                r.run();
            } catch (Throwable t) {
                ErrorEventFactory.fromThrowable(t).handle();
            }
        };

        if (Platform.isFxApplicationThread()) {
            catcher.run();
        } else {
            Platform.runLater(catcher);
        }
    }

    public static void runLaterIfNeededBlocking(Runnable r) {
        if (!canRunPlatform()) {
            return;
        }

        Runnable catcher = () -> {
            try {
                r.run();
            } catch (Throwable t) {
                ErrorEventFactory.fromThrowable(t).handle();
            }
        };

        if (!Platform.isFxApplicationThread()) {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.runLater(() -> {
                catcher.run();
                latch.countDown();
            });
            try {
                // Stop waiting if the platform thread becomes unavailable in the meantime,
                // e.g. if it is blocked by an external shutdown. Otherwise, this would wait forever
                while (!latch.await(20, TimeUnit.MILLISECONDS)) {
                    if (!canRunPlatform()) {
                        break;
                    }
                }
            } catch (InterruptedException ignored) {
            }
        } else {
            catcher.run();
        }
    }
}
