package io.xpipe.app.hub.creation;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.category.StoreCategoryWrapper;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Pos;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.AnchorPane;
import javafx.scene.layout.Region;

import atlantafx.base.theme.Styles;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.ArrayList;
import java.util.function.Function;
import java.util.function.Predicate;

@RequiredArgsConstructor
public class StoreChoiceComp<T extends DataStore> extends SimpleRegionBuilder {

    private final ObjectProperty<DataStoreEntryRef<T>> selected;

    private StoreChoicePopover<T> popover;

    @Setter
    private boolean editable = true;

    private DataStoreEntryRef<T> resetValue;
    private boolean clearable = true;

    public StoreChoiceComp(
            DataStoreEntry self,
            ObjectProperty<DataStoreEntryRef<T>> selected,
            Class<?> storeClass,
            Predicate<DataStoreEntryRef<T>> applicableCheck,
            StoreCategoryWrapper categoryRoot,
            boolean requireComplete,
            DataStoreCreationCategory creationCategory) {
        this(self, selected, storeClass, applicableCheck, categoryRoot, null, requireComplete, creationCategory);
    }

    public StoreChoiceComp(
            DataStoreEntry self,
            ObjectProperty<DataStoreEntryRef<T>> selected,
            Class<?> storeClass,
            Predicate<DataStoreEntryRef<T>> applicableCheck,
            StoreCategoryWrapper categoryRoot,
            StoreCategoryWrapper explicitCategory,
            boolean requireComplete,
            DataStoreCreationCategory creationCategory) {
        this.selected = selected;
        this.popover = new StoreChoicePopover<>(
                self,
                selected,
                storeClass,
                applicableCheck,
                categoryRoot,
                explicitCategory,
                requireComplete,
                StoreViewState.get().getAllConnectionsCategory().equals(categoryRoot)
                        ? "selectConnection"
                        : "selectEntry",
                "noCompatibleConnection",
                creationCategory);
    }

    public StoreChoiceComp(
            DataStoreEntry self,
            ObjectProperty<DataStoreEntryRef<T>> selected,
            Class<?> storeClass,
            Predicate<DataStoreEntryRef<T>> applicableCheck,
            StoreCategoryWrapper initialCategory,
            DataStoreCreationCategory creationCategory) {
        this(self, selected, storeClass, applicableCheck, initialCategory, true, creationCategory);
    }

    public StoreChoiceComp<T> resetTo(DataStoreEntryRef<T> value) {
        this.resetValue = value;
        return this;
    }

    public StoreChoiceComp<T> clearable(boolean clearable) {
        this.clearable = clearable;
        return this;
    }

    private DataStoreEntry displayedEntry() {
        return selected.getValue() != null ? selected.getValue().get() : null;
    }

    private boolean canReset() {
        if (!clearable || selected.getValue() == null) {
            return false;
        }

        return resetValue == null || !selected.getValue().get().equals(resetValue.get());
    }

    private void reset() {
        if (canReset()) {
            selected.setValue(resetValue);
        }
    }

    protected String toName(DataStoreEntry entry) {
        if (entry == null) {
            return null;
        }

        return DataStorage.get().getStoreEntryDisplayName(entry);
    }

    protected String toGraphic(DataStoreEntry entry) {
        if (entry == null) {
            return null;
        }

        return entry.getEffectiveIconFile();
    }

    private ObservableValue<String> wrapperProperty(Function<StoreEntryWrapper, ObservableValue<String>> f) {
        return selected.flatMap(ref -> StoreViewState.get()
                .getEntryWrapperIfPresent(ref.get())
                .map(f)
                .orElse(null));
    }

    @Override
    protected Region createSimple() {
        // The selected entry stays the same after an edit, so also listen to its wrapper
        var wrapperName = wrapperProperty(StoreEntryWrapper::getName);
        var wrapperIcon = wrapperProperty(StoreEntryWrapper::getIconFile);
        var graphic = new LabelGraphic.NodeGraphic(() -> PrettyImageHelper.ofFixedSize(
                        Bindings.createStringBinding(
                                () -> {
                                    return toGraphic(displayedEntry());
                                },
                                selected,
                                wrapperIcon),
                        16,
                        16)
                .build());
        var button = new ButtonComp(
                Bindings.createStringBinding(
                        () -> {
                            return toName(displayedEntry());
                        },
                        selected,
                        wrapperName),
                graphic,
                () -> {});
        button.describe(d -> d.name(Bindings.createStringBinding(
                () -> {
                    var entry = displayedEntry();
                    return entry != null ? toName(entry) : AppI18n.get("selectConnection");
                },
                selected,
                wrapperName,
                AppI18n.activeLanguage())));
        button.apply(struc -> {
                    struc.setMaxWidth(20000);
                    struc.setAlignment(Pos.CENTER_LEFT);
                    struc.setOnAction(event -> {
                        popover.show(struc);
                        event.consume();
                    });
                    struc.setOnMouseClicked(event -> {
                        if (event.getButton() != MouseButton.SECONDARY) {
                            return;
                        }

                        reset();
                        event.consume();
                    });
                })
                .style("choice-comp");

        if (editable) {
            button.style(Styles.LEFT_PILL);
        }

        var editGraphic = new LabelGraphic.IconGraphic("mdal-edit");
        var editButton = new ButtonComp(null, editGraphic, () -> {
            var ref = selected.getValue();
            StoreCreationDialog.showEdit(ref.get());
        });
        editButton.disable(Bindings.createBooleanBinding(
                () -> {
                    return selected.getValue() == null
                            || selected.get().get().getProvider() == null
                            || !selected.get().get().getProvider().canConfigure();
                },
                selected));
        editButton.describe(d -> d.nameKey("edit"));

        var l = new ArrayList<BaseRegionBuilder<?, ?>>();
        l.add(RegionBuilder.of(() -> createSelectorPane(button)).hgrow());
        if (editable) {
            l.add(editButton);
        }
        var box = new InputGroupComp(l);
        box.setMainReference(0);
        box.style("store-choice-comp");
        return box.build();
    }

    private AnchorPane createSelectorPane(ButtonComp button) {
        var r = button.build();

        var dropdownIcon = new FontIcon("mdal-keyboard_arrow_down");
        dropdownIcon.setDisable(true);
        dropdownIcon.setPickOnBounds(false);
        dropdownIcon.visibleProperty().bind(r.disabledProperty().not());
        AppFontSizes.xl(dropdownIcon);

        var pane = new AnchorPane(r, dropdownIcon);
        r.prefHeightProperty().bind(pane.heightProperty());
        pane.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                r.requestFocus();
            }
        });
        pane.heightProperty().subscribe(number -> {
            AnchorPane.setTopAnchor(dropdownIcon, number.doubleValue() / 3.3);
        });
        AnchorPane.setRightAnchor(dropdownIcon, 7.0);
        AnchorPane.setRightAnchor(r, 0.0);
        AnchorPane.setLeftAnchor(r, 0.0);
        pane.setPickOnBounds(false);
        pane.setMaxWidth(20000);

        var clearButton = new IconButtonComp("mdi2c-close", () -> {
            reset();
            Platform.runLater(() -> {
                pane.requestFocus();
            });
        });
        clearButton.describe(d -> d.nameKey("clear"));
        clearButton.style(Styles.FLAT);
        clearButton.hide(Bindings.createBooleanBinding(() -> !canReset(), selected)
                .or(pane.disabledProperty()));
        clearButton.apply(struc -> {
            struc.setOpacity(0.7);
            struc.getStyleClass().add("clear-button");
            AppFontSizes.xs(struc);
            AnchorPane.setRightAnchor(struc, 30.0);
            AnchorPane.setTopAnchor(struc, 3.0);
            AnchorPane.setBottomAnchor(struc, 3.0);
        });
        pane.getChildren().add(clearButton.build());
        return pane;
    }
}
