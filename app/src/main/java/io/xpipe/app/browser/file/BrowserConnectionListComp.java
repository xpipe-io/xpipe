package io.xpipe.app.browser.file;

import io.xpipe.app.comp.*;
import io.xpipe.app.comp.base.LabelComp;
import io.xpipe.app.comp.base.StackComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.category.StoreCategoryWrapper;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreFilter;
import io.xpipe.app.hub.section.StoreSection;
import io.xpipe.app.hub.section.StoreSectionMiniComp;
import io.xpipe.app.hub.section.StoreSectionSelector;
import io.xpipe.app.hub.section.StoreSectionState;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.storage.DataStoreEntry;

import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.scene.control.Button;
import javafx.scene.layout.Region;

import java.util.HashSet;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

public final class BrowserConnectionListComp extends SimpleRegionBuilder {

    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final PseudoClass BUSY = PseudoClass.getPseudoClass("busy");
    private final ObservableValue<DataStoreEntry> selected;
    private final Predicate<StoreEntryWrapper> applicable;
    private final BiConsumer<StoreEntryWrapper, BooleanProperty> action;
    private final Property<StoreCategoryWrapper> category;
    private final Property<StoreFilter> filter;

    public BrowserConnectionListComp(
            ObservableValue<DataStoreEntry> selected,
            Predicate<StoreEntryWrapper> applicable,
            BiConsumer<StoreEntryWrapper, BooleanProperty> action,
            Property<StoreCategoryWrapper> category,
            Property<StoreFilter> filter) {
        this.selected = selected;
        this.applicable = applicable;
        this.action = action;
        this.category = category;
        this.filter = filter;
    }

    @Override
    protected Region createSimple() {
        var busyEntries = FXCollections.<StoreSection>observableSet(new HashSet<>());
        BiConsumer<StoreSection, RegionBuilder<Button>> augment = (s, comp) -> {
            comp.disable(Bindings.createBooleanBinding(
                    () -> {
                        return busyEntries.contains(s) || !applicable.test(s.getWrapper());
                    },
                    busyEntries));
            comp.apply(struc -> {
                Listeners.listenWeak(struc, selected, (button, newValue) -> {
                    PlatformThread.runLaterIfNeeded(() -> {
                        button.pseudoClassStateChanged(
                                SELECTED,
                                newValue != null
                                        && newValue.equals(s.getWrapper().getEntry()));
                    });
                });
                // The binding only observes the set weakly, the button keeps it alive
                var busy = Bindings.createBooleanBinding(() -> busyEntries.contains(s), busyEntries);
                BindingsHelper.preserve(struc, busy);
                busy.addListener((observable, oldValue, newValue) -> {
                    PlatformThread.runLaterIfNeeded(() -> {
                        struc.pseudoClassStateChanged(BUSY, newValue);
                    });
                });
            });
        };

        var selector = new StoreSectionSelector() {

            @Override
            public boolean excludeNonShown() {
                return true;
            }

            @Override
            public boolean matches(StoreEntryWrapper wrapper) {
                return applicable.test(wrapper);
            }
        };
        var sectionState = new StoreSectionState(
                filter, selector, category, FXCollections.emptyObservableList(), new ReadOnlyBooleanWrapper(true));
        var section = new StoreSectionMiniComp(
                sectionState.getRootSection(),
                augment,
                selectedAction -> {
                    BooleanProperty busy = new SimpleBooleanProperty(false);
                    action.accept(selectedAction.getWrapper(), busy);
                    busy.addListener((observable, oldValue, newValue) -> {
                        if (newValue) {
                            busyEntries.add(selectedAction);
                        } else {
                            busyEntries.remove(selectedAction);
                        }
                    });
                },
                false);

        section.vgrow();
        section.style("bookmark-list");

        var shownChildren = sectionState.getRootSection().getShownChildren().getList();
        var emptyLabel = new LabelComp(
                AppI18n.observable("noMatchingEntries"),
                new ReadOnlyObjectWrapper<>(new LabelGraphic.IconGraphic("mdi2f-filter")));
        emptyLabel.fontSm();
        emptyLabel.hide(Bindings.isNotEmpty(shownChildren));
        emptyLabel.minHeight(80);

        var stack = new StackComp(List.of(emptyLabel, section));
        return stack.build();
    }

    private boolean filter(StoreEntryWrapper w) {
        return applicable.test(w);
    }
}
