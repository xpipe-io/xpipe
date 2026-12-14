package io.xpipe.app.hub.action.impl;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.hub.action.StoreActionCategory;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.FixedHierarchyStore;

import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class RefreshChildrenHubLeafProvider implements HubLeafProvider<FixedHierarchyStore> {

    @Override
    public StoreActionCategory getCategory() {
        return StoreActionCategory.OPEN;
    }

    @Override
    public boolean isMajor() {
        return true;
    }

    @Override
    public boolean isApplicable(DataStoreEntryRef<FixedHierarchyStore> o) {
        return o.getStore().canManuallyRefresh();
    }

    @Override
    public ObservableValue<String> getName(DataStoreEntryRef<FixedHierarchyStore> store) {
        return AppI18n.observable("refresh");
    }

    @Override
    public LabelGraphic getIcon(DataStoreEntryRef<FixedHierarchyStore> store) {
        return new LabelGraphic.IconGraphic("mdi2r-refresh");
    }

    @Override
    public Class<FixedHierarchyStore> getApplicableClass() {
        return FixedHierarchyStore.class;
    }

    @Override
    public boolean isDefault() {
        return true;
    }

    @Override
    public String getId() {
        return "refreshStoreChildren";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<FixedHierarchyStore> {

        @Override
        public void executeImpl() {
            var hadChildren = !DataStorage.get().getStoreChildren(ref.get()).isEmpty();
            var success = DataStorage.get().refreshChildren(ref.get());
            if (success && !hadChildren) {
                // The entry might have been removed while refreshing
                var section = StoreViewState.get()
                        .getEntryWrapperIfPresent(ref.get())
                        .flatMap(w -> StoreViewState.get().getSectionForWrapper(w));
                if (section.isPresent() && section.get().getShownChildren().getList().isEmpty()) {
                    ref.getStore().enableShowAll();
                }
            }
            ref.get().setExpanded(true);
            StoreViewState.get().triggerStoreListVisibilityUpdate();
        }
    }
}
