package io.xpipe.app.hub.section;

import io.xpipe.app.hub.category.StoreCategoryWrapper;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreFilter;
import io.xpipe.app.hub.list.StoreSectionDrag;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.util.ObservableSubscriber;

import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import lombok.Getter;

import java.util.HashSet;
import java.util.List;

public class StoreSectionState {

    private final ObservableList<StoreEntryWrapper> all;
    private final ObservableSubscriber entriesListRefreshTrigger;
    private final ObservableSubscriber entriesListVisibilityTrigger;

    private final ObservableValue<StoreFilter> filter;
    private final StoreSectionSelector selector;
    private final ObservableValue<StoreCategoryWrapper> category;
    private final ObservableList<StoreEntryWrapper> selected;
    private final ObservableValue<StoreSectionSortMode> sortMode;
    private final ObservableValue<StoreSectionDrag> dragOperation;
    private final ObservableList<StoreEntryWrapper> added = FXCollections.observableArrayList();
    private final IntegerProperty orderUpdateIndex = new SimpleIntegerProperty();
    private final ObservableBooleanValue enabled;

    @Getter
    private final StoreSection rootSection;

    public StoreSectionState(
            ObservableValue<StoreFilter> filter,
            StoreSectionSelector selector,
            ObservableValue<StoreCategoryWrapper> category,
            ObservableList<StoreEntryWrapper> selected,
            ObservableBooleanValue enabled) {
        var svs = StoreViewState.get();
        this(
                StoreViewState.get().getAllEntries().getList(),
                StoreViewState.get().getEntriesListRefreshTrigger(),
                StoreViewState.get().getEntriesListVisibilityTrigger(),
                filter,
                selector,
                category,
                selected,
                svs.getSortMode(),
                StoreViewState.get().getSectionDragOperation(),
                enabled);
    }

    public StoreSectionState(
            ObservableList<StoreEntryWrapper> all,
            ObservableSubscriber entriesListRefreshTrigger,
            ObservableSubscriber entriesListVisibilityTrigger,
            ObservableValue<StoreFilter> filter,
            StoreSectionSelector selector,
            ObservableValue<StoreCategoryWrapper> category,
            ObservableList<StoreEntryWrapper> selected,
            ObservableValue<StoreSectionSortMode> sortMode,
            ObservableValue<StoreSectionDrag> dragOperation,
            ObservableBooleanValue enabled) {
        this.all = all;
        this.entriesListRefreshTrigger = entriesListRefreshTrigger;
        this.entriesListVisibilityTrigger = entriesListVisibilityTrigger;
        this.filter = filter;
        this.selector = selector;
        this.category = category;
        this.selected = selected;
        this.sortMode = sortMode;
        this.dragOperation = dragOperation;
        this.enabled = enabled;
        this.rootSection = new StoreSection(null, 0);

        addListeners();
    }

    private void updateAll() {
        var parents = new HashSet<StoreEntryWrapper>();
        var config = new StoreSectionConfig(
                parents,
                selector,
                filter.getValue(),
                category.getValue(),
                new HashSet<>(selected),
                dragOperation.getValue(),
                new HashSet<>(added));
        rootSection.refreshAll(all, config, 0, orderUpdateIndex.get());
        rootSection.refreshShown(config);
        rootSection.apply(false);
    }

    private void updateShown(boolean alwaysUpdateAll) {
        var parents = new HashSet<StoreEntryWrapper>();
        var config = new StoreSectionConfig(
                parents,
                selector,
                filter.getValue(),
                category.getValue(),
                new HashSet<>(selected),
                dragOperation.getValue(),
                new HashSet<>(added));
        rootSection.refreshShown(config);
        rootSection.apply(alwaysUpdateAll);
    }

    private void addListeners() {
        Listeners.attachList(enabled, all, (change) -> {
            if (change != null) {
                while (change.next()) {
                    if (change.wasAdded()) {
                        added.addAll(change.getAddedSubList());
                    }
                }
            }
            updateAll();
        });

        Listeners.attachList(enabled, selected, () -> {
            updateShown(false);
        });

        Listeners.attach(enabled, filter, () -> {
            added.clear();
            updateShown(false);
        });

        // The shown information only depends on the category through the child lists, for which changes are detected
        Listeners.attach(enabled, category, () -> {
            updateShown(false);
        });

        var draggedSelection = DerivedObservableList.<StoreEntryWrapper>arrayList(true);
        Listeners.attach(enabled, dragOperation, () -> {
            draggedSelection.setContent(
                    dragOperation.getValue() != null ? dragOperation.getValue().getSelection() : List.of());
        });
        Listeners.subscribeList(draggedSelection.getList(), () -> {
            updateShown(false);
        });

        Listeners.attach(enabled, sortMode, () -> {
            orderUpdateIndex.setValue(orderUpdateIndex.get() + 1);
            updateAll();
        });

        Listeners.triggerWeak(entriesListVisibilityTrigger, this, sec -> {
            if (!sec.enabled.get()) {
                return;
            }

            sec.updateShown(true);
        });

        Listeners.triggerWeak(entriesListRefreshTrigger, this, sec -> {
            if (!sec.enabled.get()) {
                return;
            }

            sec.orderUpdateIndex.setValue(sec.orderUpdateIndex.get() + 1);
            sec.updateAll();
        });
    }
}
