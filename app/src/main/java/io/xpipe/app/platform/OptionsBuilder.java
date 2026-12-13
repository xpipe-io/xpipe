package io.xpipe.app.platform;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.secret.InPlaceSecretValue;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.Checkable;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.GuiDialog;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.LicenseProvider;

import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Orientation;
import javafx.scene.control.ComboBox;
import javafx.scene.layout.Region;

import atlantafx.base.controls.Spacer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

public class OptionsBuilder {

    public <V, T> ObjectProperty<T> map(Property<V> prop, Function<V, T> function) {
        var mapped = new SimpleObjectProperty<T>();
        prop.subscribe(v -> {
            if (mappingUpdate.get()) {
                return;
            }

            try (var ignored = new BooleanScope(mappingUpdate).start()) {
                mapped.setValue(function.apply(v));
            }
        });
        return mapped;
    }

    public <V, T, R> ObjectProperty<R> map(Property<V> prop, Function<V, T> function, Function<T, R> subFunction) {
        var mapped = new SimpleObjectProperty<R>();
        prop.subscribe(v -> {
            if (mappingUpdate.get()) {
                return;
            }

            T t = function.apply(v);
            R r = t != null ? subFunction.apply(t) : null;
            try (var ignored = new BooleanScope(mappingUpdate).start()) {
                mapped.setValue(r);
            }
        });
        return mapped;
    }

    private final Validator ownValidator;
    private final List<Validator> allValidators = new ArrayList<>();
    private final List<Check> allChecks = new ArrayList<>();
    private final List<OptionsComp.Entry> entries = new ArrayList<>();
    private final List<ObservableValue<?>> props = new ArrayList<>();

    private ObservableValue<String> name;
    private ObservableValue<String> description;
    private String documentationLink;
    private BaseRegionBuilder<?, ?> comp;
    private BaseRegionBuilder<?, ?> lastCompHeadReference;
    private ObservableValue<String> lastNameReference;
    private boolean focusFirstIncomplete = true;

    private final BooleanProperty mappingUpdate = new SimpleBooleanProperty();

    public OptionsBuilder disableFirstIncompleteFocus() {
        focusFirstIncomplete = false;
        return this;
    }

    public OptionsBuilder() {
        this.ownValidator = new SimpleValidator();
        this.allValidators.add(ownValidator);
    }

    public OptionsBuilder(Validator validator) {
        this.ownValidator = validator;
        this.allValidators.add(ownValidator);
    }

    public List<ObservableValue<?>> getProperties() {
        return props;
    }

    public Validator buildEffectiveValidator() {
        return new ChainedValidator(allValidators);
    }

    public OptionsBuilder choice(IntegerProperty selectedIndex, Map<ObservableValue<String>, OptionsBuilder> options) {
        return choice(selectedIndex, options, null);
    }

    public OptionsBuilder choice(
            IntegerProperty selectedIndex,
            Map<ObservableValue<String>, OptionsBuilder> options,
            Function<ComboBox<ChoicePaneComp.Entry>, Region> transformer) {
        var list = options.entrySet().stream()
                .map(e -> new ChoicePaneComp.Entry(
                        e.getKey(), e.getValue() != null ? e.getValue().buildComp() : null))
                .toList();
        var validatorList = options.values().stream()
                .map(builder -> builder != null ? builder.buildEffectiveValidator() : new SimpleValidator())
                .toList();
        var selected =
                new SimpleObjectProperty<>(selectedIndex.getValue() != -1 ? list.get(selectedIndex.getValue()) : null);
        selected.addListener((observable, oldValue, newValue) -> {
            selectedIndex.setValue(newValue != null ? list.indexOf(newValue) : -1);
        });
        selectedIndex.addListener((observable, oldValue, newValue) -> {
            selected.setValue(selectedIndex.getValue() != -1 ? list.get(newValue.intValue()) : null);
            Platform.runLater(() -> {
                if (selectedIndex.getValue() != -1) {
                    validatorList.get(selectedIndex.getValue()).validate();
                }
            });
        });
        var pane = new ChoicePaneComp(list, selected);
        if (transformer != null) {
            pane.setTransformer(transformer);
        }

        var validatorMap = new LinkedHashMap<ChoicePaneComp.Entry, Validator>();
        for (int i = 0; i < list.size(); i++) {
            validatorMap.put(list.get(i), validatorList.get(i));
        }
        validatorMap.put(null, new SimpleValidator());
        var orVal = new ExclusiveValidator<>(validatorMap, selected);

        options.values().forEach(builder -> {
            if (builder != null) {
                props.addAll(builder.props);
            }
        });
        props.add(selectedIndex);
        allValidators.add(orVal);
        pushComp(pane);
        return this;
    }

    private void finishCurrent() {
        if (comp == null) {
            return;
        }

        var entry = new OptionsComp.Entry(description, documentationLink, name, comp);
        description = null;
        documentationLink = null;
        name = null;
        lastNameReference = null;
        comp = null;
        lastCompHeadReference = null;
        entries.add(entry);
    }

    public OptionsBuilder nameAndDescription(String key) {
        return name(key).description(key + "Description");
    }

    public OptionsBuilder nameAndDescription(ObservableValue<String> key) {
        return name(AppI18n.observable(key))
                .description(AppI18n.observable(BindingsHelper.map(key, k -> k + "Description")));
    }

    public OptionsBuilder subAdvanced(OptionsBuilder builder, String trackKey) {
        name("advanced");
        subExpandable("showAdvancedOptions", builder, trackKey);
        return this;
    }

    public OptionsBuilder subExpandable(String key, OptionsBuilder builder, String trackKey) {
        var javaType =
                JacksonMapper.getDefault().getTypeFactory().constructCollectionLikeType(List.class, String.class);
        var expanded = trackKey != null
                && AppCache.getNonNull("advancedExpanded", javaType, () -> List.of())
                        .contains(trackKey);

        sub(builder, null);
        var subComp = this.comp;
        var pane = new SimpleTitledPaneComp(AppI18n.observable(key), subComp, true);
        pane.apply(struc -> {
            struc.setExpanded(expanded);
            struc.expandedProperty().addListener((observable, oldValue, newValue) -> {
                var l = new ArrayList<>(AppCache.getNonNull("advancedExpanded", javaType, () -> List.of()));
                if (newValue) {
                    l.add(trackKey);
                } else {
                    l.remove(trackKey);
                }
                AppCache.update("advancedExpanded", l);
            });
        });
        this.comp = pane;
        this.lastCompHeadReference = comp;
        return this;
    }

    public OptionsBuilder sub(OptionsBuilder builder) {
        return sub(builder, null);
    }

    public OptionsBuilder sub(OptionsBuilder builder, Property<?> prop) {
        props.addAll(builder.props);
        allValidators.add(builder.buildEffectiveValidator());
        if (builder.focusFirstIncomplete) {
            allChecks.addAll(builder.allChecks);
        }
        if (prop != null) {
            props.add(prop);
        }
        var c = builder.lastCompHeadReference;
        var n = builder.lastNameReference;
        pushComp(builder.buildComp());
        if (c != null) {
            lastCompHeadReference = c;
        }
        if (n != null) {
            lastNameReference = n;
        }
        return this;
    }

    public OptionsBuilder title(String titleKey) {
        finishCurrent();
        entries.add(new OptionsComp.Entry(
                null, null, null, new LabelComp(AppI18n.observable(titleKey)).style("title-header").fontXxl()));
        return this;
    }

    public OptionsBuilder title(ObservableValue<String> title) {
        finishCurrent();
        entries.add(new OptionsComp.Entry(
                null, null, null, new LabelComp(title).style("title-header").fontXxl()));
        return this;
    }

    public OptionsBuilder pref(Object property) {
        var mapping = AppPrefs.get().getMapping(property);
        pref(
                mapping.getKey(),
                mapping.isRequiresRestart(),
                mapping.getLicenseFeatureId(),
                mapping.getDocumentationLink());
        return this;
    }

    public OptionsBuilder pref(
            String key, boolean requiresRestart, String licenseFeatureId, DocumentationLink documentationLink) {
        var name = key;
        name(name);
        if (requiresRestart) {
            description(AppI18n.observable(name + "Description").map(s -> s + "\n\n" + AppI18n.get("requiresRestart")));
        } else {
            description(AppI18n.observable(name + "Description"));
        }
        if (documentationLink != null) {
            documentationLink(documentationLink);
        }
        if (licenseFeatureId != null) {
            licenseRequirement(licenseFeatureId);
        }
        return this;
    }

    public OptionsBuilder licenseRequirement(String featureId) {
        var f = LicenseProvider.get().getFeature(featureId);
        name = f.suffixObservable(name);
        lastNameReference = name;
        return this;
    }

    public OptionsBuilder check(Function<Validator, Check> c) {
        var check = c.apply(ownValidator);
        lastCompHeadReference.apply(s -> {
            check.decorates(s);
        });
        allChecks.add(check);
        return this;
    }

    public OptionsBuilder check(Check c) {
        lastCompHeadReference.apply(s -> c.decorates(s));
        allChecks.add(c);
        return this;
    }

    public OptionsBuilder disable() {
        lastCompHeadReference.disable(new ReadOnlyBooleanWrapper(true));
        return this;
    }

    public OptionsBuilder disable(ObservableValue<Boolean> b) {
        lastCompHeadReference.disable(b);
        return this;
    }

    public OptionsBuilder hide(boolean b) {
        return hide(new ReadOnlyBooleanWrapper(b));
    }

    public OptionsBuilder show(boolean b) {
        return show(new ReadOnlyBooleanWrapper(b));
    }

    public OptionsBuilder show(ObservableValue<Boolean> b) {
        lastCompHeadReference.show(b);
        return this;
    }

    public OptionsBuilder hide(ObservableValue<Boolean> b) {
        lastCompHeadReference.hide(b);
        return this;
    }

    public OptionsBuilder disable(boolean b) {
        lastCompHeadReference.disable(new ReadOnlyBooleanWrapper(b));
        return this;
    }

    public OptionsBuilder nonNull() {
        var e = lastNameReference;
        var p = props.getLast();
        return check(Validator.nonNull(ownValidator, e, p));
    }

    @SuppressWarnings("unchecked")
    public OptionsBuilder checkComplete() {
        var p = props.getLast();
        return check(Validator.create(ownValidator, (ObservableValue<? extends Checkable>) p));
    }

    public OptionsBuilder nonNullIf(ObservableValue<Boolean> b) {
        var e = lastNameReference;
        var p = props.getLast();
        return check(Validator.nonNullIf(ownValidator, e, p, b));
    }

    private void pushComp(BaseRegionBuilder<?, ?> comp) {
        finishCurrent();
        this.comp = comp;
        this.lastCompHeadReference = comp;
    }

    public OptionsBuilder addInteger(Property<Integer> prop) {
        var comp = new IntFieldComp(prop);
        pushComp(comp);
        props.add(prop);
        return this;
    }

    public OptionsBuilder addToggle(Property<Boolean> prop) {
        var comp = new ToggleSwitchComp(prop, null, null);
        pushComp(comp);
        props.add(prop);
        return this;
    }

    public OptionsBuilder addStaticString(Object o) {
        return addStaticString(new ReadOnlyStringWrapper(o != null ? o.toString() : null));
    }

    public OptionsBuilder addStaticString(ObservableValue<String> s) {
        var prop = new SimpleStringProperty();
        s.subscribe(prop::set);
        var comp = new TextFieldComp(prop);
        comp.apply(struc -> {
            BindingsHelper.preserve(struc, s);
            struc.setEditable(false);
            struc.setOpacity(0.9);
            struc.setFocusTraversable(false);
        });
        pushComp(comp);
        return this;
    }

    public OptionsBuilder addString(Property<String> prop) {
        var comp = new TextFieldComp(prop);
        pushComp(comp);
        props.add(prop);
        return this;
    }

    public OptionsBuilder maxWidth(int width) {
        finishCurrent();
        for (OptionsComp.Entry entry : entries) {
            if (entry.comp() instanceof ButtonComp || entry.comp() instanceof TestButtonComp) {
                continue;
            }

            entry.comp().maxWidth(width);
        }
        return this;
    }

    public OptionsBuilder spacer(double size) {
        return addComp(RegionBuilder.of(() -> new Spacer(size, Orientation.VERTICAL)));
    }

    public OptionsBuilder name(String nameKey) {
        finishCurrent();
        name = AppI18n.observable(nameKey);
        lastNameReference = name;
        return this;
    }

    public OptionsBuilder name(ObservableValue<String> name) {
        finishCurrent();
        this.name = name;
        lastNameReference = name;
        return this;
    }

    public OptionsBuilder description(String descriptionKey) {
        finishCurrent();
        description = AppI18n.observable(descriptionKey);
        return this;
    }

    public OptionsBuilder description(ObservableValue<String> description) {
        finishCurrent();
        this.description = description;
        return this;
    }

    public OptionsBuilder documentationLink(String link) {
        finishCurrent();
        documentationLink = link;
        return this;
    }

    public OptionsBuilder documentationLink(DocumentationLink link) {
        finishCurrent();
        documentationLink = link != null ? link.getLink() : null;
        return this;
    }

    public OptionsBuilder addComp(BaseRegionBuilder<?, ?> comp) {
        pushComp(comp);
        return this;
    }

    public OptionsBuilder addComp(BaseRegionBuilder<?, ?> comp, Property<?> prop) {
        pushComp(comp);
        props.add(prop);
        return this;
    }

    public OptionsBuilder addProperty(ObservableValue<?> prop) {
        props.add(prop);
        return this;
    }

    public <T> OptionsBuilder addProperty(ObservableList<T> prop) {
        // For updating the options builder binding on list change, it doesn't support observable lists
        var listHashProp = new SimpleIntegerProperty(0);
        prop.addListener((ListChangeListener<T>) c -> {
            listHashProp.set(c.getList().hashCode());
        });
        addProperty(listHashProp);
        return this;
    }

    public OptionsBuilder addSecret(ObjectProperty<InPlaceSecretValue> prop, boolean copy) {
        var comp = new SecretFieldComp(prop, copy);
        pushComp(comp);
        props.add(prop);
        return this;
    }

    @SafeVarargs
    public final <T, V extends T> OptionsBuilder bind(Supplier<V> creator, Property<T>... toSet) {
        props.forEach(prop -> {
            prop.addListener((c, o, n) -> {
                if (mappingUpdate.get()) {
                    return;
                }

                for (Property<T> p : toSet) {
                    p.setValue(creator.get());
                }
            });
        });
        for (Property<T> p : toSet) {
            p.setValue(creator.get());
        }
        return this;
    }

    public final <T, V extends T> OptionsBuilder bindChoice(
            Supplier<Property<? extends V>> creator, Property<T> toSet) {
        var current = new AtomicReference<Property<? extends V>>(creator.get());
        var listener = new ChangeListener<V>() {
            @Override
            public void changed(ObservableValue<? extends V> observable, V oldValue, V newValue) {
                if (mappingUpdate.get()) {
                    return;
                }

                toSet.setValue(newValue);
            }
        };
        current.get().addListener(listener);
        props.forEach(prop -> {
            prop.addListener((c, o, n) -> {
                if (mappingUpdate.get()) {
                    return;
                }

                current.get().removeListener(listener);
                current.set(creator.get());
                toSet.setValue(current.get().getValue());
                current.get().addListener(listener);
            });
        });
        return this;
    }

    public OptionsComp buildComp() {
        finishCurrent();
        var comp = new OptionsComp(entries, focusFirstIncomplete ? allChecks : List.of());
        return comp;
    }

    public Region build() {
        return buildComp().build();
    }

    public GuiDialog buildDialog() {
        return new GuiDialog(this);
    }
}
