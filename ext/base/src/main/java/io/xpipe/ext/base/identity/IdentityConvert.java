package io.xpipe.ext.base.identity;

import io.xpipe.app.hub.creation.StoreCreationDialog;
import io.xpipe.app.identity.KeyFileIdentityStrategy;
import io.xpipe.app.secret.OptionalEncryptedValue;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreAccessScope;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.util.ThreadHelper;

import java.util.List;
import java.util.function.Consumer;

public class IdentityConvert {

    public static void syncLocal(
            DataStoreEntryRef<LocalIdentityStore> ref,
            boolean selectCategory,
            Consumer<DataStoreEntryRef<SyncedIdentityStore>> consumer) {
        if (DataStorage.get().getEffectiveReadOnlyState(ref.get())) {
            ErrorEventFactory.fromMessage("Unable to convert " + ref.get().getName() + " as it is read-only")
                    .expected()
                    .handle();
            return;
        }

        var st = ref.getStore();
        var sshIdentity = st.getSshIdentity();
        // A synced identity requires a synced key file. If that is declined, the dialog still asks for it
        if (sshIdentity instanceof KeyFileIdentityStrategy f
                && f.getFile() != null
                && !f.getFile().isInDataDirectory()) {
            sshIdentity = f.syncFile(DataStoreAccessScope.encryption());
        }

        var synced = SyncedIdentityStore.builder()
                .username(st.getUsername().get())
                .password(OptionalEncryptedValue.of(st.getPassword(), DataStoreAccessScope.encryption()))
                .sshIdentity(OptionalEncryptedValue.of(sshIdentity, DataStoreAccessScope.encryption()))
                .build();
        StoreCreationDialog.showEdit(ref.get(), synced, true, selectCategory, updated -> {
            if (updated.getStore() instanceof SyncedIdentityStore) {
                consumer.accept(updated.ref());
            }
        });
    }

    public static boolean canSyncGroup(DataStoreEntryRef<? extends GroupIdentityStore> ref) {
        return DataStorage.get().syncEnabled()
                && ref.getStore().areAnyChildrenLocal()
                && ref.getStore().areAllIdentitiesAccessible()
                && !ref.getStore().hasNestedGroupIdentities();
    }

    public static void syncGroup(DataStoreEntryRef<? extends GroupIdentityStore> ref) {
        syncGroupIdentities(ref, ref.getStore().getAvailableIdentities(), 0);
    }

    private static void syncGroupIdentities(
            DataStoreEntryRef<? extends GroupIdentityStore> ref, List<DataStoreEntryRef<IdentityStore>> list, int index) {
        if (index >= list.size()) {
            if (!DataStorage.get().isInSyncedIdentities(ref.get())) {
                DataStorage.get()
                        .moveEntryToCategory(
                                ref.get(),
                                DataStorage.get()
                                        .getStoreCategoryIfPresent(DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID)
                                        .orElseThrow());
            }
            return;
        }

        var current = list.get(index);
        if (current.getStore() instanceof LocalIdentityStore) {
            syncLocal(current.asNeeded(), true, ignored -> {
                // The next identity can wait on a confirmation, which should not hold up the completion of this one
                ThreadHelper.runAsync(() -> {
                    syncGroupIdentities(ref, list, index + 1);
                });
            });
        } else {
            syncGroupIdentities(ref, list, index + 1);
        }
    }

    public static void createMulti(
            IdentityValue val, boolean moveToSync, Consumer<DataStoreEntryRef<MultiIdentityStore>> consumer) {
        if (!(val instanceof IdentityValue.Ref ref)) {
            throw new IllegalArgumentException("Not a identity reference");
        }

        var synced = MultiIdentityStore.builder()
                .identities(List.of(ref.getRef().get().getUuid()))
                .build();
        StoreCreationDialog.showCreation(
                ref.getRef().get().getName() + "-multi",
                synced,
                DataStoreCreationCategory.IDENTITY,
                created -> {
                    if (created.getStore() instanceof MultiIdentityStore) {
                        if (moveToSync) {
                            var cat = DataStorage.get()
                                    .getStoreCategoryIfPresent(created.getCategoryUuid())
                                    .orElseThrow();
                            var inSynced = DataStorage.get().getCategoryParentHierarchy(cat).stream()
                                    .anyMatch(dataStoreCategory -> dataStoreCategory
                                            .getUuid()
                                            .equals(DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID));
                            var targetCategory = DataStorage.get()
                                    .getStoreCategoryIfPresent(
                                            inSynced
                                                    ? created.getCategoryUuid()
                                                    : DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID)
                                    .orElseThrow();
                            DataStorage.get().moveEntryToCategory(created, targetCategory);
                        }
                        consumer.accept(created.ref());
                    }
                },
                false);
    }
}
