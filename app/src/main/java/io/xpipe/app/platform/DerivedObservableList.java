package io.xpipe.app.platform;

import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.beans.WeakInvalidationListener;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.WeakListChangeListener;

import lombok.Getter;
import lombok.Value;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

@Getter
public class DerivedObservableList<T> {

    private final List<T> backingList;
    private final ObservableList<T> list;
    private final boolean unique;

    public DerivedObservableList(List<T> backingList, ObservableList<T> list, boolean unique) {
        this.backingList = backingList;
        this.list = list;
        this.unique = unique;
    }

    public static <T> DerivedObservableList<T> synchronizedArrayList(boolean unique) {
        var list = new ArrayList<T>();
        return new DerivedObservableList<>(
                list, FXCollections.synchronizedObservableList(FXCollections.observableList(list)), unique);
    }

    public static <T> DerivedObservableList<T> arrayList(boolean unique) {
        var list = new ArrayList<T>();
        return new DerivedObservableList<>(list, FXCollections.observableList(list), unique);
    }

    public static <T> DerivedObservableList<T> wrap(ObservableList<T> list, boolean unique) {
        return new DerivedObservableList<>(null, list, unique);
    }

    private <V> DerivedObservableList<V> createNewDerived() {
        var name = list.getClass().getSimpleName();
        var backingList = new ArrayList<V>();
        var l = name.toLowerCase(Locale.ROOT).contains("synchronized")
                ? FXCollections.synchronizedObservableList(FXCollections.observableList(backingList))
                : FXCollections.observableList(backingList);
        var derived = new DerivedObservableList<>(backingList, l, unique);
        return derived;
    }

    // Sources only reference derived lists weakly, so each derived list keeps its own listeners to the parent alive
    // by creating those fake retainer listeners
    private static void retain(ObservableList<?> list, Object o) {
        list.addListener(new Retainer(o));
    }

    @Value
    private static class Retainer implements InvalidationListener {

        Object retained;

        @Override
        public void invalidated(Observable observable) {}
    }

    public boolean setContent(List<? extends T> newList) {
        synchronized (list) {
            if (list.equals(newList)) {
                return false;
            }

            if (list.size() == 0) {
                list.addAll(newList);
                return true;
            }

            if (newList.size() == 0) {
                list.clear();
                return true;
            }
        }

        if (unique) {
            setContentUnique(newList);
        } else {
            setContentNonUnique(newList);
        }
        return true;
    }

    private void setContentNonUnique(List<? extends T> newList) {
        var target = list;
        var targetSet = new HashSet<T>();
        synchronized (target) {
            targetSet.addAll(target);

            var newSet = new HashSet<>(newList);

            // Only add missing element
            if (target.size() + 1 == newList.size() && newSet.containsAll(targetSet)) {
                var l = new HashSet<>(newSet);
                l.removeAll(targetSet);
                if (l.size() > 0) {
                    var found = l.iterator().next();
                    var index = newList.indexOf(found);
                    var candidate = new ArrayList<>(target);
                    candidate.add(index, found);
                    // The other elements might have been reordered
                    if (candidate.equals(newList)) {
                        target.add(index, found);
                        return;
                    }
                }
            }

            // Only remove not needed element
            if (target.size() - 1 == newList.size() && targetSet.containsAll(newSet)) {
                var l = new HashSet<>(targetSet);
                l.removeAll(newSet);
                if (l.size() > 0) {
                    var toRemove = l.iterator().next();
                    var candidate = new ArrayList<>(target);
                    candidate.remove(toRemove);
                    // The other elements might have been reordered
                    if (candidate.equals(newList)) {
                        target.remove(toRemove);
                        return;
                    }
                }
            }

            // Other cases are more difficult
            target.setAll(newList);
        }
    }

    private int indexOfFromStart(List<? extends T> list, T value, int start) {
        for (int i = start; i < list.size(); i++) {
            if (Objects.equals(list.get(i), value)) {
                return i;
            }
        }
        return -1;
    }

    private void setContentUnique(List<? extends T> newList) {
        synchronized (list) {
            // Addition
            var newSet = new HashSet<>(newList);
            if (newSet.containsAll(list)) {
                var listSet = new HashSet<>(list);

                var l = new ArrayList<>(newList);
                l.removeIf(t -> !listSet.contains(t));
                // Reordering occurred
                if (!l.equals(list)) {
                    list.setAll(newList);
                    return;
                }

                var start = 0;
                for (int end = 0; end <= list.size(); end++) {
                    var index = end < list.size() ? indexOfFromStart(newList, list.get(end), end) : newList.size();
                    for (; start < index; start++) {
                        list.add(start, newList.get(start));
                    }
                    start = index + 1;
                }
                return;
            }

            // Removal
            var listSet = new HashSet<>(list);
            if (listSet.containsAll(newList)) {
                var toRemove = new ArrayList<>(list);
                toRemove.removeIf(t -> newSet.contains(t));
                list.removeAll(toRemove);

                // Reordering occurred
                if (!list.equals(newList)) {
                    list.setAll(newList);
                    return;
                }

                return;
            }

            // Other cases are more difficult
            list.setAll(newList);
        }
    }

    private Stream<T> listStream() {
        if (backingList != null) {
            return backingList.stream();
        }

        return list.stream();
    }

    public <V> DerivedObservableList<V> mapped(Function<T, V> map) {
        var cache = new HashMap<T, V>();
        var l1 = this.<V>createNewDerived();
        Runnable runnable = () -> {
            List<V> toApply;
            synchronized (list) {
                var listSet = new HashSet<>(list);
                cache.keySet().removeIf(t -> !listSet.contains(t));
                toApply = listStream()
                        .map(v -> {
                            if (!cache.containsKey(v)) {
                                cache.put(v, map.apply(v));
                            }

                            return cache.get(v);
                        })
                        .toList();
            }
            l1.setContent(toApply);
        };
        runnable.run();
        ListChangeListener<T> listener = c -> runnable.run();
        list.addListener(new WeakListChangeListener<>(listener));
        retain(l1.list, listener);
        return l1;
    }

    public DerivedObservableList<T> filtered(Predicate<T> predicate) {
        return filtered(new ReadOnlyObjectWrapper<>(predicate));
    }

    public DerivedObservableList<T> filtered(Predicate<T> predicate, Observable... observables) {
        var object = new SimpleObjectProperty<>(predicate);
        InvalidationListener listener = obs -> {
            object.set(new Predicate<>() {
                @Override
                public boolean test(T v) {
                    return predicate.test(v);
                }
            });
        };
        for (var observable : observables) {
            observable.addListener(new WeakInvalidationListener(listener));
        }
        var d = filtered(object);
        retain(d.list, listener);
        return d;
    }

    public DerivedObservableList<T> filtered(ObservableValue<Predicate<T>> predicate) {
        var d = this.<T>createNewDerived();
        Runnable runnable = () -> {
            List<T> toApply;
            synchronized (list) {
                toApply = predicate.getValue() != null
                        ? listStream().filter(predicate.getValue()).toList()
                        : list;
            }
            d.setContent(toApply);
        };
        runnable.run();
        ListChangeListener<T> listener = c -> runnable.run();
        list.addListener(new WeakListChangeListener<>(listener));
        InvalidationListener predicateListener = observable -> runnable.run();
        predicate.addListener(new WeakInvalidationListener(predicateListener));
        retain(d.list, listener);
        retain(d.list, predicateListener);
        return d;
    }

    public DerivedObservableList<T> sorted(Comparator<T> comp, Observable... observables) {
        return sorted(Bindings.createObjectBinding(
                () -> {
                    return new Comparator<>() {
                        @Override
                        public int compare(T o1, T o2) {
                            return comp.compare(o1, o2);
                        }
                    };
                },
                observables));
    }

    public DerivedObservableList<T> sorted(ObservableValue<Comparator<T>> comp) {
        var d = this.<T>createNewDerived();
        Runnable runnable = () -> {
            List<T> toApply;
            synchronized (list) {
                toApply = listStream().sorted(comp.getValue()).toList();
            }
            d.setContent(toApply);
        };
        runnable.run();
        ListChangeListener<T> listener = c -> runnable.run();
        list.addListener(new WeakListChangeListener<>(listener));
        InvalidationListener compListener = observable -> d.list.sort(comp.getValue());
        comp.addListener(new WeakInvalidationListener(compListener));
        retain(d.list, listener);
        retain(d.list, compListener);
        return d;
    }
}
