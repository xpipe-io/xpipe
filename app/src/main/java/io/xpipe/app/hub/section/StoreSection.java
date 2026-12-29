package io.xpipe.app.hub.section;

import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;

import javafx.collections.ObservableList;

import lombok.Getter;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Getter
public class StoreSection {

    private final StoreEntryWrapper wrapper;
    private final int depth;

    private final DerivedObservableList<StoreSection> allChildren;
    private final DerivedObservableList<StoreSection> shownChildren;

    private final DerivedObservableList<StoreSection> allChildrenToApply;
    private final DerivedObservableList<StoreSection> shownChildrenToApply;

    public StoreSection(StoreEntryWrapper wrapper, int depth) {
        this.wrapper = wrapper;
        this.depth = depth;
        this.allChildren = DerivedObservableList.arrayList(true);
        this.shownChildren = DerivedObservableList.arrayList(true);
        this.allChildrenToApply = DerivedObservableList.arrayList(true);
        this.shownChildrenToApply = DerivedObservableList.arrayList(true);
    }

    public DataStoreEntry getEntry() {
        return wrapper.getEntry();
    }

    public void apply(boolean alwaysUpdateAll) {
        var updates = new LinkedHashSet<StoreEntryWrapper>();
        // The information is only built from the sections of the hub, not from the ones of other lists
        var hub = this == StoreViewState.get().getCurrentTopLevelSection();
        applyLists(alwaysUpdateAll, hub, updates);
        // The wrappers look up their section from the root, which only works once all parent lists are applied
        updates.forEach(StoreEntryWrapper::update);
    }

    private void applyLists(boolean alwaysUpdateAll, boolean hub, Set<StoreEntryWrapper> updates) {
        // Apply changes to newly added ones before they are added to reduce updates while active
        for (StoreSection child : shownChildrenToApply.getList()) {
            child.applyLists(alwaysUpdateAll, hub, updates);
        }

        //        var delayedUpdates = new HashSet<StoreSection>();
        //        delayedUpdates.addAll(allChildrenToApply.getList());
        //        delayedUpdates.addAll(allChildren.getList());
        //        shownChildrenToApply.getList().forEach(delayedUpdates::remove);

        var allChanged = allChildren.setContent(allChildrenToApply.getList());
        var shownChanged = shownChildren.setContent(shownChildrenToApply.getList());

        for (StoreSection s : shownChildren.getList()) {
            // An entry can have multiple sections, of which a different one might have been shown before
            var sectionChanged = hub && s.getWrapper().getInformationSection() != s;
            if (alwaysUpdateAll || allChanged || shownChanged || sectionChanged) {
                updates.add(s.getWrapper());
            }
        }

        // The information of this entry might depend on its children, e.g. for count badges
        if ((allChanged || shownChanged) && wrapper != null) {
            updates.add(wrapper);
        }

        //        // Apply changes to other ones after they are removed to reduce updates while active
        //        for (StoreSection child : delayedUpdates) {
        //            child.apply();
        //        }
    }

    public void refreshAll(
            ObservableList<StoreEntryWrapper> all,
            StoreSectionConfig config,
            int depth,
            int orderUpdateIndex) {
        if (wrapper != null) {
            if (wrapper.getEntry().getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
                allChildrenToApply.setContent(List.of());
                shownChildrenToApply.setContent(List.of());
                return;
            }

            if (!StoreViewState.get().contains(wrapper)) {
                allChildrenToApply.setContent(List.of());
                shownChildrenToApply.setContent(List.of());
                return;
            }
        }

        var withParentConfig = config.withParent(wrapper);
        var applicable = wrapper != null
                ? StoreViewState.get().getAllEntries().getList().stream()
                        .filter(other -> withParentConfig.isChild(this, other))
                        .toList()
                : all.stream().filter(withParentConfig::isTop).toList();

        var existingByEntry = allChildren.getList().stream()
                .collect(Collectors.toMap(StoreSection::getEntry, s -> s, (a, b) -> a));
        var newAll = applicable.stream()
                .map(w -> {
                    var existing = existingByEntry.get(w.getEntry());
                    return existing != null ? existing : new StoreSection(w, depth + 1);
                })
                .toList();

        allChildrenToApply.setContent(newAll);
        sort(allChildrenToApply.getList(), orderUpdateIndex);

        for (StoreSection child : allChildrenToApply.getList()) {
            child.refreshAll(all, withParentConfig, depth + 1, orderUpdateIndex);
        }
    }

    public void refreshShown(StoreSectionConfig config) {
        if (wrapper != null) {
            if (wrapper.getEntry().getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
                allChildrenToApply.setContent(List.of());
                shownChildrenToApply.setContent(List.of());
                return;
            }

            if (!StoreViewState.get().contains(wrapper)) {
                allChildrenToApply.setContent(List.of());
                shownChildrenToApply.setContent(List.of());
                return;
            }
        }

        var withParentConfig = config.withParent(wrapper);
        shownChildrenToApply.setContent(allChildrenToApply.getList().stream()
                .filter(other -> {
                    return wrapper != null ? withParentConfig.showChild(other) : withParentConfig.showTop(other);
                })
                .toList());

        for (StoreSection child : allChildrenToApply.getList()) {
            child.refreshShown(withParentConfig);
        }
    }

    private void sort(List<StoreSection> list, int orderUpdateIndex) {
        var customComparator = wrapper != null && wrapper.getEntry().getProvider() != null
                ? wrapper.getEntry().getProvider().getComparator()
                : null;
        var sortMode = StoreViewState.get().createEffectiveSortMode(customComparator, orderUpdateIndex);
        list.sort((o1, o2) -> {
            var r = sortMode.compare(o1, o2);
            if (r != 0) {
                return r;
            }

            return sortMode.compare(o1, o2);
        });
    }

    public boolean anyMatches(Predicate<StoreEntryWrapper> c) {
        return c == null
                || (wrapper != null && c.test(wrapper))
                || allChildren.getList().stream().anyMatch(storeEntrySection -> storeEntrySection.anyMatches(c));
    }

    public void insertSections(List<StoreEntryWrapper> all, int index, boolean after, boolean topLevel) {
        // Entries can be removed while a drag is in progress
        var selection = all.stream().filter(StoreViewState.get()::contains).toList();
        List<StoreSection> l = shownChildren.getList();
        if (l.isEmpty()) {
            for (StoreEntryWrapper section : selection) {
                DataStorage.get().setPinToTop(section.getEntry(), false);
            }
            return;
        }

        // Insert at top or bottom
        var top = index == 0 && !after;
        var bottom = index == l.size() - 1 && after;
        if (top || bottom) {
            var ref = top ? l.getFirst() : l.getLast();
            var orderIndex = ref.getWrapper().getOrderIndex().get();
            if (StoreSectionSortMode.INDEX_DESC.equals(
                            StoreViewState.get().getSortMode().getValue())
                    ^ bottom) {
                var off = Math.min(0.5, Math.ceil(orderIndex) - orderIndex);
                if (off == 0.0) {
                    off = 0.5;
                }
                orderSelection(selection, orderIndex, off, topLevel);
            } else {
                var off = Math.max(-0.5, Math.floor(orderIndex) - orderIndex);
                if (off == 0.0) {
                    off = -0.5;
                }
                orderSelection(selection, orderIndex, off, topLevel);
            }
            return;
        }

        var min = l.get(index - (after ? 0 : 1)).getWrapper().getOrderIndex().get();
        var max = l.get(index + (after ? 1 : 0)).getWrapper().getOrderIndex().get();
        var off = Math.clamp(max - min, -0.5, 0.5);
        orderSelection(selection, min, off, topLevel);
    }

    private void orderSelection(List<StoreEntryWrapper> selection, double start, double off, boolean topLevel) {
        var inc = off / (selection.size() + 1);
        for (int i = 0; i < selection.size(); i++) {
            var w = selection.get(i);
            w.orderWithIndex(start + (i + 1) * inc);

            var parent = DataStorage.get().getDefaultDisplayParent(w.getEntry());
            var category = StoreViewState.get().getActiveCategory().getValue().getCategory();
            var isChildInSelection = parent.isPresent()
                    && !DataStorage.get().isRootEntry(w.getEntry(), category)
                    && selection.stream().anyMatch(other -> other.getEntry().equals(parent.get()));
            if (!isChildInSelection) {
                DataStorage.get().setPinToTop(w.getEntry(), topLevel);
            }
        }
    }
}
