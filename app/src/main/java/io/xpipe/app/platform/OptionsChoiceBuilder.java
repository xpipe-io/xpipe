package io.xpipe.app.platform;

import io.xpipe.app.comp.base.ChoicePaneComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.issue.ErrorEventFactory;

import io.xpipe.app.util.LombokHelper;
import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.ComboBox;
import javafx.scene.layout.Region;

import lombok.Builder;
import lombok.SneakyThrows;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;

@Builder
public class OptionsChoiceBuilder {

    private final Property<?> property;
    private final List<Class<?>> available;
    private final Function<ComboBox<ChoicePaneComp.Entry>, Region> transformer;
    private final boolean allowNull;
    private final Object customConfiguration;
    // Applied to newly created default instances, but not to an existing value
    private final Function<Object, Object> defaultTransformer;

    @SneakyThrows
    private String createIdForClass(Class<?> c) {
        var customPlain = Arrays.stream(c.getDeclaredMethods())
                .filter(m -> m.getName().equals("getOptionsNameKey") && m.getParameters().length == 0)
                .findFirst();
        if (customPlain.isPresent()) {
            return (String) customPlain.get().invoke(null);
        }

        var customConfig = Arrays.stream(c.getDeclaredMethods())
                .filter(m -> m.getName().equals("getOptionsNameKey") && m.getParameters().length == 1)
                .findFirst();
        if (customConfig.isPresent()) {
            return (String) customConfig.get().invoke(null, customConfiguration);
        }

        return LombokHelper.getJsonTypeId(c);
    }

    private static Method findCreateOptionsMethod(Class<?> c) {
        return Arrays.stream(c.getDeclaredMethods())
                .filter(method -> method.getName().equals("createOptions"))
                .findFirst()
                .orElse(null);
    }

    private static OptionsBuilder createOptionsForClass(
            Class<?> c, Property<Object> property, Object customConfiguration) {
        var method = findCreateOptionsMethod(c);
        if (method == null) {
            return null;
        }

        try {
            method.setAccessible(true);
            var r = method.getParameters().length == 2
                    ? method.invoke(null, property, customConfiguration)
                    : method.invoke(null, property);
            if (r != null) {
                return (OptionsBuilder) r;
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
        return new OptionsBuilder();
    }

    public static Object createDefaultInstanceForClass(Class<?> c) {
        // A missing method just means that the class does not support this way of creating a default instance
        try {
            var cd = c.getDeclaredMethod("createDefault");
            cd.setAccessible(true);
            var defValue = cd.invoke(null);
            return defValue;
        } catch (NoSuchMethodException ignored) {
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }

        try {
            var bm = c.getDeclaredMethod("builder");
            bm.setAccessible(true);
            var b = bm.invoke(null);
            var m = b.getClass().getDeclaredMethod("build");
            m.setAccessible(true);
            var defValue = c.cast(m.invoke(b));
            return defValue;
        } catch (NoSuchMethodException ignored) {
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }

        try {
            var defConstructor = c.getDeclaredConstructor();
            defConstructor.setAccessible(true);
            var defValue = defConstructor.newInstance();
            return defValue;
        } catch (NoSuchMethodException ignored) {
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
        return null;
    }

    private Object createDefaultValue(Class<?> c) {
        var value = createDefaultInstanceForClass(c);
        if (value == null || defaultTransformer == null) {
            return value;
        }

        try {
            return defaultTransformer.apply(value);
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return value;
        }
    }

    @SuppressWarnings("unchecked")
    public <T> OptionsBuilder build() {
        Property<T> s = (Property<T>) property;
        var initial = s.getValue();
        var selectedIndex = s.getValue() == null
                ? (allowNull ? 0 : -1)
                : available.stream()
                        .filter(c -> c.equals(s.getValue().getClass()))
                        .findFirst()
                        .map(c -> available.indexOf(c) + (allowNull ? 1 : 0))
                        .orElse(-1);
        var selected = new SimpleIntegerProperty(selectedIndex);

        var properties = new ArrayList<Property<Object>>();
        if (allowNull) {
            properties.add(new SimpleObjectProperty<>());
        }
        for (Class<?> aClass : available) {
            var compatible = s.getValue() != null && aClass.equals(s.getValue().getClass());
            properties.add(new SimpleObjectProperty<>(compatible ? s.getValue() : createDefaultValue(aClass)));
        }

        var available = this.available;
        var offset = allowNull ? 1 : 0;
        Listeners.listenWeak(selected, properties, property, (sel, props, newValue) -> {
            if (newValue == null) {
                sel.set(offset - 1);
                return;
            }

            for (int i = 0; i < available.size(); i++) {
                var c = available.get(i);
                if (c.equals(newValue.getClass())) {
                    props.get(i + offset).setValue(newValue);
                    sel.setValue(i + offset);
                    break;
                }
            }
        });

        var map = new LinkedHashMap<ObservableValue<String>, OptionsBuilder>();
        for (int i = 0; i < available.size(); i++) {
            var name = AppI18n.observable(createIdForClass(available.get(i)));
            // Translations are cached per key, so classes with the same name key would collapse into one entry
            // and shift all following indices
            if (map.containsKey(name)) {
                name = name.map(n -> n);
            }
            map.put(
                    name,
                    createOptionsForClass(
                            available.get(i), properties.get(i + (allowNull ? 1 : 0)), customConfiguration));
        }
        if (allowNull) {
            var key = AppI18n.observable("none");
            if (map.containsKey(key)) {
                map.putFirst(AppI18n.observable("empty"), new OptionsBuilder());
            } else {
                map.putFirst(key, new OptionsBuilder());
            }
        }

        var options = new OptionsBuilder()
                .choice(selected, map, transformer)
                .bindChoice(
                        () -> {
                            if (selected.get() == -1) {
                                return new ReadOnlyObjectWrapper<>(initial);
                            }

                            var prop = properties.get(selected.get());
                            return (Property<? extends T>) prop;
                        },
                        s);
        return options;
    }
}
