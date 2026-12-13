package io.xpipe.app.storage;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.ext.DataStorageExtensionProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.secret.DataStorageAccessHandler;
import io.xpipe.app.store.AccessScopeStore;
import io.xpipe.app.store.LocalStore;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import lombok.Getter;
import org.apache.commons.io.FileUtils;
import tools.jackson.core.exc.JacksonIOException;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

public class StandardStorage extends DataStorage {

    @Getter
    private final DataStorageSyncHandler dataStorageSyncHandler;

    @Getter
    private DataStorageAccessHandler dataStorageAccessHandler;

    private final ReentrantLock busyIo = new ReentrantLock();

    @Getter
    private boolean disposed;

    private boolean saveQueued;

    @Getter
    private int initialInaccessibleEntryCount;

    StandardStorage() {
        this.dataStorageSyncHandler = DataStorageSyncHandler.getInstance();
    }

    public void pullManually() {
        if (!busyIo.tryLock()) {
            return;
        }
        dataStorageSyncHandler.pullManually();
        busyIo.unlock();
    }

    @Override
    public void pushManually() {
        if (!busyIo.tryLock()) {
            return;
        }
        dataStorageSyncHandler.pushManually();
        busyIo.unlock();
    }

    private void startSyncWatcher() {
        GlobalTimer.scheduleUntil(Duration.ofSeconds(20), false, () -> {
            ThreadHelper.runAsync(() -> {
                if (!busyIo.tryLock()) {
                    return;
                }
                dataStorageSyncHandler.refreshRemoteData();
                busyIo.unlock();
            });
            return false;
        });
    }

    public void reloadContent() {
        if (AppOperationMode.isInShutdown()) {
            return;
        }

        busyIo.lock();
        try {
            var initialLoad = getStoreEntries().size() == 0;
            var storesDir = getStoresDir();
            var categoriesDir = getCategoriesDir();
            var dataDir = getDataDir();
            var iconsDir = getIconsDir();

            try {
                FileUtils.forceMkdir(storesDir.toFile());
                FileUtils.forceMkdir(categoriesDir.toFile());
                FileUtils.forceMkdir(dataDir.toFile());
                FileUtils.forceMkdir(iconsDir.toFile());
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable("Unable to create vault directory", e)
                        .terminal(true)
                        .build()
                        .handle();
            }

            for (DataStoreCategory cat : new ArrayList<>(storeCategories)) {
                if (cat.getSyncableFiles().stream().noneMatch(Files::exists)) {
                    deleteStoreCategory(cat, false, false);
                }
            }

            var laterAddedEntries = new HashSet<DataStoreEntry>();
            var entryDirCount = new AtomicInteger();
            // Apply updates only after all new entries are added so that references can be resolved
            var pendingUpdates = new LinkedHashMap<DataStoreEntry, DataStoreEntry>();
            var exception = new AtomicReference<Exception>();
            try {
                try (var cats = Files.list(categoriesDir)) {
                    cats.filter(Files::isDirectory).forEach(path -> {
                        try {
                            var c = DataStoreCategory.fromDirectory(path);
                            if (c.isEmpty()) {
                                return;
                            }

                            if (initialLoad) {
                                storeCategories.add(c.get());
                                return;
                            }

                            var existing = getStoreCategoryIfPresent(c.get().getUuid());
                            if (existing.isPresent()) {
                                if (existing.get().isChangedForReload(c.get())) {
                                    existing.get().applyChanges(c.get());
                                }
                                return;
                            }

                            addStoreCategory(c.get());
                        } catch (JacksonIOException ex) {
                            // IO exceptions are not expected
                            exception.set(new IOException("Unable to read vault data from " + path, ex));
                        } catch (Exception ex) {
                            // Data corruption and schema changes are expected
                            ErrorEventFactory.fromThrowable(ex)
                                    .expected()
                                    .omit()
                                    .build()
                                    .handle();
                        }
                    });
                }

                setupBuiltinCategories();
                selectedCategory = getStoreCategoryIfPresent(DEFAULT_CATEGORY_UUID).orElseThrow();

                for (DataStoreEntry entry : new ArrayList<>(getStoreEntries())) {
                    if (entry.getSyncableFiles().stream().noneMatch(Files::exists)) {
                        deleteStoreEntry(entry);
                    }
                }

                try (var dirs = Files.list(storesDir)) {
                    dirs.filter(Files::isDirectory).forEach(path -> {
                        if (!path.getFileName().toString().equals(LOCAL_ID.toString())
                                && Files.exists(path.resolve("entry.json"))) {
                            entryDirCount.incrementAndGet();
                        }

                        try {
                            var entry = DataStoreEntry.fromDirectory(path);
                            if (entry.isEmpty()) {
                                return;
                            }

                            if (initialLoad) {
                                var foundCat = getStoreCategoryIfPresent(entry.get().getCategoryUuid());
                                if (foundCat.isEmpty()) {
                                    entry.get().setCategoryUuid(null);
                                }

                                storeEntries.put(entry.get(), entry.get());
                                return;
                            }

                            var existing = getStoreEntryIfPresent(entry.get().getUuid());
                            if (existing.isPresent()) {
                                if (existing.get().isChangedForReload(entry.get())) {
                                    pendingUpdates.put(existing.get(), entry.get());
                                }
                                return;
                            }

                            laterAddedEntries.add(entry.get());
                            storeEntries.put(entry.get(), entry.get());
                        } catch (IOException | JacksonIOException ex) {
                            // IO exceptions are not expected
                            exception.set(new IOException("Unable to read vault data from " + path, ex));
                        } catch (Exception ex) {
                            // Data corruption and schema changes are expected
                            ErrorEventFactory.fromThrowable(ex)
                                    .expected()
                                    .omit()
                                    .build()
                                    .handle();
                        }
                    });

                    pendingUpdates.forEach((existing, entry) -> {
                        try {
                            // Don't count external changes as a local modification
                            updateEntry(existing, entry, false);
                        } catch (Exception ex) {
                            ErrorEventFactory.fromThrowable(ex)
                                    .expected()
                                    .omit()
                                    .build()
                                    .handle();
                        }
                    });

                    storeEntriesSet.forEach(e -> {
                        if (e.getCategoryUuid() == null
                                || getStoreCategoryIfPresent(e.getCategoryUuid()).isEmpty()) {
                            e.setCategoryUuid(DEFAULT_CATEGORY_UUID);
                        }

                        if (e.getCategoryUuid() != null && e.getCategoryUuid().equals(ALL_CONNECTIONS_CATEGORY_UUID)) {
                            e.setCategoryUuid(DEFAULT_CATEGORY_UUID);
                        }
                    });
                }
            } catch (IOException ex) {
                ErrorEventFactory.fromThrowable(ex).terminal(true).build().handle();
            }

            // Show one exception, but only on initial load so that every sync reload doesn't show it again
            if (exception.get() != null) {
                ErrorEventFactory.fromThrowable(exception.get())
                        .expected()
                        .omitted(!initialLoad)
                        .handle();
            }

            var hasFixedLocal = storeEntriesSet.stream()
                    .anyMatch(dataStoreEntry -> dataStoreEntry.getUuid().equals(LOCAL_ID));
            if (hasFixedLocal) {
                var local = getStoreEntry(LOCAL_ID);
                if (local.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
                    try {
                        storeEntries.remove(local);
                        local.deleteFromDisk();
                        hasFixedLocal = false;
                    } catch (IOException ex) {
                        ErrorEventFactory.fromThrowable(ex)
                                .terminal(true)
                                .expected()
                                .build()
                                .handle();
                    }
                }
            }

            if (!hasFixedLocal) {
                var e = DataStoreEntry.createNew(
                        LOCAL_ID, DataStorage.DEFAULT_CATEGORY_UUID, "Local Machine", new LocalStore());
                e.setDirectory(getStoresDir().resolve(LOCAL_ID.toString()));
                e.setOrderIndex(getNextOrderIndex());
                storeEntries.put(e, e);
                e.validate();
            }

            var local = DataStorage.get().getStoreEntry(LOCAL_ID);
            if (storeEntriesSet.stream().noneMatch(entry -> entry.getColor() != null)) {
                local.setColor(DataStoreColor.BLUE);
            }

            // Reload stores, this time with all entry refs present
            // These do however not have a completed validity yet
            refreshStoreEntries();

            // Remove inaccessible entries early, as we don't depend on valid stores for the access scopes
            // This will remove all generally unavailable entries
            // However, specific ones that are inaccessible like role-based ones will stay and be removed later on
            // All entries have been read again at this point, so the ones that are still inaccessible will be added again
            var previouslyInaccessible = new HashSet<>(storeEntriesInaccessible.keySet());
            storeEntriesInaccessible.clear();
            filterInaccessibleEntries();

            // Bring entries into completed validity if possible
            // Needed for chained stores
            refreshStoreEntries();
            if (initialLoad) {
                // Let providers work on complete stores
                callProviders();
            }
            // Update validities after any possible changes
            refreshStoreEntries();
            // Add any possible missing synthetic parents
            storeEntriesSet.forEach(entry -> {
                var syntheticParent = getSyntheticParent(entry);
                syntheticParent.ifPresent(entry1 -> {
                    addStoreEntryIfNotPresent(entry1);
                });
            });
            entriesAvailable = true;
            // Update validities from synthetic parent changes and entries available flag changes
            refreshStoreEntries();

            // The principals might have changed externally
            refreshStoreEntriesEncryption();

            double maxOrderIndex = 0;
            for (DataStoreEntry e : storeEntriesSet) {
                if (e.getOrderIndex() > maxOrderIndex) {
                    maxOrderIndex = e.orderIndex;
                }
            }
            for (DataStoreCategory c : storeCategories) {
                if (c.getOrderIndex() > maxOrderIndex) {
                    maxOrderIndex = c.getOrderIndex();
                }
            }
            orderCounter = (int) Math.ceil(maxOrderIndex + 1.0);

            // Older entries and categories might not have an order index set
            // As they would all share the same index, they could not be reordered relative to each other
            storeCategories.stream()
                    .filter(c -> c.getOrderIndex() == 0.0)
                    .sorted(Comparator.comparing(DataStorageElement::getCreated))
                    .forEach(c -> c.setOrderIndex(getNextOrderIndex()));
            storeEntriesSet.stream()
                    .filter(e -> e.getOrderIndex() == 0.0)
                    .sorted(Comparator.comparing(DataStorageElement::getCreated))
                    .forEach(e -> e.setOrderIndex(getNextOrderIndex()));

            // Remove inaccessible entries again when everything is valid, although normally this shouldn't change anything
            filterInaccessibleEntries();

            // Only add new stores if really necessary
            laterAddedEntries.stream()
                    .filter(dataStoreEntry -> storeEntries.containsKey(dataStoreEntry))
                    .forEach(e -> {
                        storeEntries.remove(e);
                        addStoreEntryIfNotPresent(e);
                    });

            if (initialLoad) {
                var hasUsableEntries = storeEntriesSet.stream()
                        .anyMatch(e -> !e.getUuid().equals(LOCAL_ID)
                                && e.getValidity() != DataStoreEntry.Validity.LOAD_FAILED);
                initialInaccessibleEntryCount = hasUsableEntries ? 0 : entryDirCount.get();
            }

            // Remove inaccessible entries later on
            if (!initialLoad) {
                storeEntriesInaccessible.keySet().stream()
                        .filter(e -> !previouslyInaccessible.contains(e))
                        .forEach(e -> {
                            getListeners().forEach(storageListener -> storageListener.onStoreRemove(e));
                        });
            }

            // Refresh validities after entries have potentially been removed
            refreshStoreEntries();

            generateCaches();

            getListeners().forEach(storageListener -> storageListener.onStoreListUpdate());
            getListeners().forEach(storageListener -> storageListener.onCategoryListUpdate());

            this.dataStorageSyncHandler.afterStorageLoad();
        } finally {
            busyIo.unlock();
        }
    }

    public void load() {
        if (!busyIo.tryLock()) {
            return;
        }

        try {
            var dirExists = Files.isDirectory(dir);

            try {
                FileUtils.forceMkdir(dir.toFile());
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable("Unable to create vault directory", e)
                        .terminal(true)
                        .build()
                        .handle();
            }

            try {
                initSystemInfo();
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable("Unable to load vault system info", e)
                        .build()
                        .handle();
            }

            try {
                if (!dirExists) {
                    Files.writeString(
                            dir.resolve("vaultversion"), AppProperties.get().getVersion());
                }

                DataStorageCompatibilityCheck.showLegacyVaultMigrationErrorIfNeeded();

                Files.writeString(dir.resolve("vaultversion"), AppProperties.get().getVersion());
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable("Unable to load vault version data", e)
                        .terminal(true)
                        .build()
                        .handle();
            }

            try {
                dataStorageAccessHandler = DataStorageAccessHandler.getInstance();
                dataStorageAccessHandler.init();
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable("Unable to load vault access data", e)
                        .terminal(true)
                        .build()
                        .handle();
            }

            if (dataStorageAccessHandler.isAccessRestricted()) {
                AppMainWindow.loadingText("unlockingVault");
            }

            dataStorageAccessHandler.login();

            reloadContent();
        } finally {
            busyIo.unlock();
        }

        startSyncWatcher();

        // Full save on initial load
        saveAsync();
    }

    public void saveAsync() {
        // If we are already loading or saving, don't queue up another operation.
        // This could otherwise lead to thread starvation with virtual threads

        // Technically the load and save operations also return instantly if locked, but let's not even create new
        // threads here

        // Technically we would have to synchronize the saveQueued update to avoid a rare lost update
        // but in practice it doesn't really matter as the save queueing is optional
        // The last dispose save will save everything anyway, it's about optimizing before that
        if (busyIo.isLocked()) {
            saveQueued = true;
            return;
        }

        ThreadHelper.runAsync(() -> {
            save(false, false);
        });
    }

    public void save(boolean dispose, boolean forceSync) {
        try {
            // If another save operation is in progress, we have to wait on dispose
            // Otherwise the application may quit and kill the daemon thread that is performing the other save operation
            if (dispose && !busyIo.tryLock(1, TimeUnit.MINUTES)) {
                disposed = true;
                return;
            }
        } catch (InterruptedException e) {
            return;
        }

        // Wait for sync lock
        if (!dispose && forceSync) {
            busyIo.lock();
        } else if (!dispose && !busyIo.tryLock()) {
            // We don't need to wait on normal saves though
            saveQueued = true;
            return;
        }

        if (disposed) {
            busyIo.unlock();
            return;
        }

        this.saveQueued = false;

        try {
            this.dataStorageSyncHandler.setSaving(true);
            this.dataStorageSyncHandler.beforeStorageSave();

            try {
                FileUtils.forceMkdir(getStoresDir().toFile());
                FileUtils.forceMkdir(getCategoriesDir().toFile());
                FileUtils.forceMkdir(getDataDir().toFile());
                FileUtils.forceMkdir(getIconsDir().toFile());
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e)
                        .description("Unable to create storage directory " + getStoresDir())
                        .terminal(true)
                        .build()
                        .handle();
            }

            var exception = new AtomicReference<Exception>();

            storeCategories.forEach(e -> {
                try {
                    synchronized (dir) {
                        var exists = Files.exists(e.getDirectory());
                        var dirty = e.isDirty();
                        e.writeDataToDisk();
                        dataStorageSyncHandler.handleCategory(e, exists, dirty);
                    }
                } catch (IOException ex) {
                    // IO exceptions are not expected
                    exception.set(ex);
                } catch (Exception ex) {
                    // Data corruption and schema changes are expected
                    ErrorEventFactory.fromThrowable(ex).expected().omit().build().handle();
                }
            });

            storeEntriesSet.forEach(e -> {
                try {
                    synchronized (dir) {
                        var exists = Files.exists(e.getDirectory());
                        var dirty = e.isDirty();
                        e.writeDataToDisk();
                        dataStorageSyncHandler.handleEntry(e, exists, dirty);
                    }
                } catch (Exception ex) {
                    // Data corruption and schema changes are expected
                    exception.set(ex);
                    ErrorEventFactory.fromThrowable(ex).expected().omit().build().handle();
                }
            });

            // Show one exception
            if (exception.get() != null) {
                ErrorEventFactory.fromThrowable(exception.get()).expected().handle();
            }

            dataStorageAccessHandler.save();
            dataStorageSyncHandler.afterStorageSave(true, dispose);
            if (dispose) {
                disposed = true;
            }
        } finally {
            this.dataStorageSyncHandler.setSaving(false);
            busyIo.unlock();
        }
        if (!dispose && saveQueued) {
            // Avoid stack overflow by doing it async
            saveAsync();
        }
    }

    @Override
    protected void deleteStoreEntryFromDisk(DataStoreEntry entry) {
        var dir = entry.getDirectory();
        if (dir != null) {
            try {
                synchronized (this.dir) {
                    FileUtils.deleteDirectory(dir.toFile());
                    dataStorageSyncHandler.handleDeletion(dir, entry.getName());
                }
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable(e).handle();
            }
        }
    }

    @Override
    protected void deleteStoreCategoryFromDisk(DataStoreCategory cat) {
        var dir = cat.getDirectory();
        if (dir != null) {
            try {
                synchronized (this.dir) {
                    FileUtils.deleteDirectory(dir.toFile());
                    dataStorageSyncHandler.handleDeletion(dir, cat.getName());
                }
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable(e).expected().handle();
            }
        }
    }

    @Override
    public Optional<DataStoreEntry> getInaccessibleEntry(UUID uuid) {
        return storeEntriesInaccessible.keySet().stream()
                .filter(entry -> entry.getUuid().equals(uuid))
                .findFirst();
    }

    @Override
    public boolean syncEnabled() {
        // Sync can get disabled for a session after a failure, the vault is still configured to sync
        return dataStorageSyncHandler.getSettings().isEnabled();
    }

    private void filterInaccessibleEntries() {
        // We can have multiple iterations in case some stores depend on others
        while (true) {
            var toRemove = getStoreEntries().stream().filter(dataStoreEntry -> shouldRemoveInaccessibleEntry(dataStoreEntry)).toList();
            if (toRemove.isEmpty()) {
                break;
            }

            toRemove.forEach(entry -> getDefaultDisplayParent(entry).ifPresent(p -> p.setChildrenCache(null)));
            toRemove.forEach(storeEntriesSet::remove);
            toRemove.forEach(this::removeFromStoreLookupCaches);
            toRemove.forEach(entry -> storeEntriesInaccessible.put(entry, entry));
        }
    }

    private boolean shouldRemoveInaccessibleEntry(DataStoreEntry entry) {
        var current = entry;
        var visited = new HashSet<DataStoreEntry>();
        while (visited.add(current)) {
            // Encrypted for someone else
            if (!current.isAccessible()) {
                return true;
            }

            // We can read the data as it is not encrypted
            // but the scope is still not available to us
            if (!current.getAccessScope().isAnyAccessible()) {
                return true;
            }

            // Custom logic for filtering
            if (current.getStore() instanceof AccessScopeStore ass && ass.filterAsInaccessible()) {
                return true;
            }

            var parent = getDefaultDisplayParent(current);
            if (parent.isEmpty()) {
                return false;
            } else {
                current = parent.get();
            }
        }

        // Parent cycle, all entries in it were checked
        return false;
    }

    private void callProviders() {
        DataStorageExtensionProvider.getAll().forEach(p -> {
            try {
                p.storageInit();
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
            }
        });
    }

    private void initSystemInfo() throws IOException {
        var file = dir.resolve("systeminfo");
        if (Files.exists(file)) {
            var read = Files.readString(file);
            if (!OsType.ofLocal().getName().equals(read)) {
                ErrorEventFactory.fromMessage(
                                "This vault was originally created on a different system running " + read
                                        + ". Sharing the same data directory between systems directly will cause some problems."
                                        + " If you want to properly synchronize connection information across many systems, you can take a look into the git vault synchronization functionality in the settings. It also supports local directory git repositories.")
                        .documentationLink(DocumentationLink.SYNC_LOCAL)
                        .expected()
                        .handle();
                var s = OsType.ofLocal().getName();
                Files.writeString(file, s);
            }
        } else {
            FileUtils.forceMkdir(dir.toFile());
            var s = OsType.ofLocal().getName();
            Files.writeString(file, s);
        }
    }
}
