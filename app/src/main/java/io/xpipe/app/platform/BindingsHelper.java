package io.xpipe.app.platform;

import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.binding.ObjectBinding;
import javafx.beans.value.ObservableValue;
import javafx.scene.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

public class BindingsHelper {

    private static final String PRESERVE_KEY = "xpipe.preserve";

    @SuppressWarnings("unchecked")
    public static void preserve(Node node, Object target) {
        var list = (List<Object>) node.getProperties().computeIfAbsent(PRESERVE_KEY, k -> new ArrayList<>());
        list.add(target);
    }

    public static <T, U> ObjectBinding<U> map(
            ObservableValue<T> observableValue, Function<? super T, ? extends U> mapper) {
        return Bindings.createObjectBinding(
                () -> {
                    return mapper.apply(observableValue.getValue());
                },
                observableValue);
    }

    public static <T> BooleanBinding mapBoolean(
            ObservableValue<T> observableValue, Function<? super T, Boolean> mapper) {
        return Bindings.createBooleanBinding(
                () -> {
                    return mapper.apply(observableValue.getValue());
                },
                observableValue);
    }

    public static <T, U> ObservableValue<U> flatMapNullable(
            ObservableValue<T> observableValue, Function<? super T, ? extends ObservableValue<? extends U>> mapper) {
        // Unlike ObservableValue::flatMap, the mapper is also called for null values
        return observableValue
                .map(Optional::of)
                .orElse(Optional.empty())
                .flatMap(o -> mapper.apply(o.orElse(null)));
    }
}
