package io.xpipe.ext.base.identity;

import io.xpipe.app.comp.base.IconButtonComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreCreationDialog;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.util.ObservableSubscriber;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleListProperty;
import javafx.collections.FXCollections;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public abstract class GroupIdentityStoreProvider extends IdentityStoreProvider {

    protected static boolean isInSyncedCategory(UUID category) {
        var cat = DataStorage.get().getStoreCategoryIfPresent(category).orElseThrow();
        return DataStorage.get().getCategoryParentHierarchy(cat).stream()
                .anyMatch(dataStoreCategory ->
                        dataStoreCategory.getUuid().equals(DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID));
    }

    protected static boolean isInSyncedCategory(DataStoreEntry entry) {
        return isInSyncedCategory(entry.getCategoryUuid());
    }

    protected static boolean isInaccessible(DataStoreEntryRef<IdentityStore> ref) {
        return !DataStorage.get().getStoreEntries().contains(ref.get());
    }

    // Adding an identity that already contains the edited one would create a loop
    protected static boolean isSelfOrContainsSelf(DataStoreEntryRef<IdentityStore> ref, DataStoreEntry existing) {
        return existing != null
                && (ref.get().equals(existing)
                        || DataStorage.get().getDependencies(ref.get()).contains(existing.ref()));
    }

    // Unavailable identities are kept in the list so that they are not lost when saving
    protected static SimpleListProperty<DataStoreEntryRef<IdentityStore>> createIdentityList(GroupIdentityStore st) {
        var initialAvailableIdentities = st.getAvailableIdentities();
        var identities = new SimpleListProperty<DataStoreEntryRef<IdentityStore>>(FXCollections.observableArrayList());
        for (UUID uuid : st.getIdentityUuids()) {
            var available = initialAvailableIdentities.stream()
                    .filter(id -> id.get().getUuid().equals(uuid))
                    .findFirst();
            if (available.isPresent()) {
                identities.add(available.get());
            } else {
                var foundInaccessible = DataStorage.get().getInaccessibleEntry(uuid);
                if (foundInaccessible.isPresent()) {
                    identities.add(foundInaccessible.get().ref());
                } else {
                    identities.add(new DataStoreEntryRef<>(DataStoreEntry.createNew(
                            uuid, DataStorage.DEFAULT_CATEGORY_UUID, AppI18n.get("unknown"), null)));
                }
            }
        }
        return identities;
    }

    protected static IconButtonComp createEditButton(
            DataStoreEntryRef<IdentityStore> ref, ObservableSubscriber listUpdate) {
        var edit = new IconButtonComp("mdi2a-account-edit", () -> {
            StoreCreationDialog.showEdit(ref.get(), (ignored) -> {
                listUpdate.trigger();
            });
        });
        edit.hide(new ReadOnlyObjectWrapper<>(ref.get().getProvider() == null || isInaccessible(ref)));
        edit.describe(d -> d.nameKey("edit"));
        return edit;
    }

    @Override
    public UUID getTargetCategory(DataStore store, UUID target) {
        var st = (GroupIdentityStore) store;
        if (st == null || !st.areAllIdentitiesAccessible()) {
            return target;
        }

        var inSynced = isInSyncedCategory(target);
        if (st.areAllChildrenSynced() && !inSynced) {
            return DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID;
        } else if (st.areAllChildrenLocal() && inSynced) {
            return DataStorage.LOCAL_IDENTITIES_CATEGORY_UUID;
        } else {
            return target;
        }
    }

    @Override
    public List<String> getSearchableTerms(DataStore store) {
        Optional<DataStoreEntryRef<IdentityStore>> active =
                switch (store) {
                    case MultiIdentityStore m -> m.getSelected();
                    case ModeIdentityStore m -> m.getEffective();
                    default -> Optional.empty();
                };
        return active.map(ref -> ref.get().getProvider().getSearchableTerms(ref.getStore()))
                .orElse(List.of());
    }

    @Override
    public boolean showIncompleteInfo() {
        return true;
    }
}
