package io.xpipe.app.storage;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.secret.SecretManager;
import io.xpipe.app.store.*;
import io.xpipe.app.util.StorePath;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.util.ValidationException;

import javafx.util.Pair;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import lombok.SneakyThrows;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public abstract class DataStorage {

    public static final UUID ALL_CONNECTIONS_CATEGORY_UUID = UUID.fromString("bfb0b51a-e7a3-4ce4-8878-8d4cb5828d6c");
    public static final UUID ALL_SCRIPTS_CATEGORY_UUID = UUID.fromString("19024cf9-d192-41a9-88a6-a22694cf716a");
    public static final UUID PREDEFINED_SCRIPTS_CATEGORY_UUID = UUID.fromString("5faf1d71-0efc-4293-8b70-299406396973");
    public static final UUID CUSTOM_SCRIPTS_CATEGORY_UUID = UUID.fromString("d3496db5-b709-41f9-abc0-ee0a660fbab9");
    public static final UUID SCRIPT_SOURCES_CATEGORY_UUID = UUID.fromString("4b766928-372b-4ac4-9d10-260ce65288cd");
    public static final UUID DEFAULT_CATEGORY_UUID = UUID.fromString("97458c07-75c0-4f9d-a06e-92d8cdf67c40");
    public static final UUID LOCAL_ID = UUID.fromString("f0ec68aa-63f5-405c-b178-9a4454556d6b");
    public static final UUID ALL_IDENTITIES_CATEGORY_UUID = UUID.fromString("23a5565d-b343-4ab2-abf4-48a5d12dda22");
    public static final UUID LOCAL_IDENTITIES_CATEGORY_UUID = UUID.fromString("e784de4e-abea-4cb8-a839-fc557cd23097");
    public static final UUID SYNCED_IDENTITIES_CATEGORY_UUID = UUID.fromString("69aa5040-28dc-451e-b4ff-1192ce5e1e3c");
    private static DataStorage INSTANCE;
    protected final Path dir;

    @Getter
    protected final List<DataStoreCategory> storeCategories;

    protected final Map<DataStoreEntry, DataStoreEntry> storeEntries;
    protected final Set<DataStoreEntry> storeEntriesSet;
    protected final Map<DataStoreEntry, DataStoreEntry> storeEntriesInaccessible;

    @Getter
    private final List<DataStorageListener> listeners = new CopyOnWriteArrayList<>();

    private final Map<DataStoreEntry, DataStoreEntry> storeEntriesInProgress = new ConcurrentHashMap<>();
    private final Map<DataStore, DataStoreEntry> identityStoreEntryMapCache = new IdentityHashMap<>();
    private final Map<DataStore, DataStoreEntry> storeEntryMapCache = new HashMap<>();
    private final Map<DataStore, DataStore> storeMoveCache = new IdentityHashMap<>();
    private final Map<UUID, DataStoreEntry> storeEntryUuidCache = new ConcurrentHashMap<>();
    private final Map<DataStoreEntry, Collection<DataStoreEntryRef<?>>> storeDependencyCache = new HashMap<>();

    @Getter
    protected boolean entriesAvailable;

    @Getter
    @Setter
    protected DataStoreCategory selectedCategory;

    protected int orderCounter;

    public DataStorage() {
        this.dir = getStorageDirectory();
        this.storeEntries = new ConcurrentHashMap<>();
        this.storeEntriesSet = storeEntries.keySet();
        this.storeEntriesInaccessible = new ConcurrentHashMap<>();
        this.storeCategories = new CopyOnWriteArrayList<>();
    }

    public static Path getStorageDirectory() {
        var dir = AppProperties.get().getDataDir().resolve("storage");
        return dir;
    }

    public static void init() {
        if (INSTANCE != null) {
            return;
        }

        INSTANCE = AppProperties.get().isPersistData() ? new StandardStorage() : new ImpersistentStorage();
        INSTANCE.load();
    }

    public static void reset() {
        if (INSTANCE == null) {
            return;
        }

        // Keep the instance until the end of the teardown as other components might still access it
        INSTANCE.dispose();
    }

    public static void release() {
        INSTANCE = null;
    }

    public static DataStorage get() {
        return INSTANCE;
    }

    public void generateCaches() {
        // Compute all display parents in one pass instead of one full scan per entry
        var entries = getStoreEntries();
        var childrenByParent = new HashMap<DataStoreEntry, Set<DataStoreEntry>>();
        for (DataStoreEntry other : entries) {
            if (other.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
                continue;
            }

            getDefaultDisplayParent(other).ifPresent(parent -> childrenByParent
                    .computeIfAbsent(parent, k -> new HashSet<>())
                    .add(other));
        }

        for (DataStoreEntry entry : entries) {
            if (entry.getValidity() == DataStoreEntry.Validity.LOAD_FAILED || entry.getChildrenCache() != null) {
                continue;
            }

            // The sections recurse through these caches, so a loop would never end
            var children = isParentLoop(entry) ? null : childrenByParent.get(entry);
            entry.setChildrenCache(children != null ? children : new HashSet<>());
        }
    }

    public abstract void pullManually();

    public abstract void pushManually();

    public abstract void reloadContent();

    public double getNextOrderIndex() {
        return orderCounter++;
    }

    public DataStoreCategory getDefaultConnectionsCategory() {
        return getStoreCategoryIfPresent(DEFAULT_CATEGORY_UUID).orElseThrow();
    }

    public DataStoreCategory getAllConnectionsCategory() {
        return getStoreCategoryIfPresent(ALL_CONNECTIONS_CATEGORY_UUID).orElseThrow();
    }

    public DataStoreCategory getAllScriptsCategory() {
        return getStoreCategoryIfPresent(ALL_SCRIPTS_CATEGORY_UUID).orElseThrow();
    }

    public DataStoreCategory getAllIdentitiesCategory() {
        return getStoreCategoryIfPresent(ALL_IDENTITIES_CATEGORY_UUID).orElseThrow();
    }

    @SneakyThrows
    private void dispose() {
        save(true, true);
        var finalizing = new ArrayList<Thread>();
        for (DataStoreEntry entry : getStoreEntries()) {
            entry.finalizeEntryAsync().ifPresent(finalizing::add);
        }

        // Prevent blocking of shutdown
        var deadline = Instant.now().plusSeconds(5);
        for (Thread thread : finalizing) {
            thread.join(Duration.between(Instant.now(), deadline));
        }
    }

    protected void setupBuiltinCategories() {
        var categoriesDir = getCategoriesDir();
        var allConnections = getStoreCategoryIfPresent(ALL_CONNECTIONS_CATEGORY_UUID);
        if (allConnections.isEmpty()) {
            var cat = DataStoreCategory.createNew(null, ALL_CONNECTIONS_CATEGORY_UUID, "All connections");
            cat.setDirectory(categoriesDir.resolve(ALL_CONNECTIONS_CATEGORY_UUID.toString()));
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
            storeCategories.add(cat);
        } else {
            allConnections.get().setParentCategory(null);
        }

        var allScripts = getStoreCategoryIfPresent(ALL_SCRIPTS_CATEGORY_UUID);
        if (allScripts.isEmpty()) {
            var cat = DataStoreCategory.createNew(null, ALL_SCRIPTS_CATEGORY_UUID, "All scripts");
            cat.setDirectory(categoriesDir.resolve(ALL_SCRIPTS_CATEGORY_UUID.toString()));
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
            storeCategories.add(cat);
        } else {
            allScripts.get().setParentCategory(null);
        }

        if (getStoreCategoryIfPresent(CUSTOM_SCRIPTS_CATEGORY_UUID).isEmpty()) {
            var cat = DataStoreCategory.createNew(ALL_SCRIPTS_CATEGORY_UUID, CUSTOM_SCRIPTS_CATEGORY_UUID, "Custom");
            cat.setDirectory(categoriesDir.resolve(CUSTOM_SCRIPTS_CATEGORY_UUID.toString()));
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
            storeCategories.add(cat);
        }

        if (getStoreCategoryIfPresent(SCRIPT_SOURCES_CATEGORY_UUID).isEmpty()) {
            var cat = DataStoreCategory.createNew(ALL_SCRIPTS_CATEGORY_UUID, SCRIPT_SOURCES_CATEGORY_UUID, "Sources");
            cat.setDirectory(categoriesDir.resolve(SCRIPT_SOURCES_CATEGORY_UUID.toString()));
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
            storeCategories.add(cat);
        }

        var allIdentities = getStoreCategoryIfPresent(ALL_IDENTITIES_CATEGORY_UUID);
        if (allIdentities.isEmpty()) {
            var cat = DataStoreCategory.createNew(null, ALL_IDENTITIES_CATEGORY_UUID, "All identities");
            cat.setDirectory(categoriesDir.resolve(ALL_IDENTITIES_CATEGORY_UUID.toString()));
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
            storeCategories.add(cat);
        } else {
            allIdentities.get().setParentCategory(null);
        }

        var localIdentities = getStoreCategoryIfPresent(LOCAL_IDENTITIES_CATEGORY_UUID);
        if (localIdentities.isEmpty()) {
            var cat =
                    DataStoreCategory.createNew(ALL_IDENTITIES_CATEGORY_UUID, LOCAL_IDENTITIES_CATEGORY_UUID, "Local");
            cat.setDirectory(categoriesDir.resolve(LOCAL_IDENTITIES_CATEGORY_UUID.toString()));
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
            storeCategories.add(cat);
        } else {
            localIdentities.get().setParentCategory(ALL_IDENTITIES_CATEGORY_UUID);
        }

        if (syncEnabled()) {
            var sharedIdentities = getStoreCategoryIfPresent(SYNCED_IDENTITIES_CATEGORY_UUID);
            if (sharedIdentities.isEmpty()) {
                var cat = DataStoreCategory.createNew(
                        ALL_IDENTITIES_CATEGORY_UUID, SYNCED_IDENTITIES_CATEGORY_UUID, "Synced");
                cat.setDirectory(categoriesDir.resolve(SYNCED_IDENTITIES_CATEGORY_UUID.toString()));
                cat.setConfig(cat.getConfig().toBuilder().sync(true).build());
                storeCategories.add(cat);
            } else {
                sharedIdentities.get().setParentCategory(ALL_IDENTITIES_CATEGORY_UUID);
            }
        }

        var def = getStoreCategoryIfPresent(DEFAULT_CATEGORY_UUID);
        if (def.isEmpty()) {
            var cat = DataStoreCategory.createNew(ALL_CONNECTIONS_CATEGORY_UUID, DEFAULT_CATEGORY_UUID, "Default");
            cat.setDirectory(categoriesDir.resolve(DEFAULT_CATEGORY_UUID.toString()));
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
            storeCategories.add(cat);
        } else {
            def.get().setParentCategory(ALL_CONNECTIONS_CATEGORY_UUID);
        }

        storeCategories.forEach(dataStoreCategory -> {
            if (dataStoreCategory.getParentCategory() != null
                    && getStoreCategoryIfPresent(dataStoreCategory.getParentCategory())
                            .isEmpty()) {
                dataStoreCategory.setParentCategory(ALL_CONNECTIONS_CATEGORY_UUID);
            } else if (dataStoreCategory.getParentCategory() == null
                    && !dataStoreCategory.getUuid().equals(ALL_CONNECTIONS_CATEGORY_UUID)
                    && !dataStoreCategory.getUuid().equals(ALL_SCRIPTS_CATEGORY_UUID)
                    && !dataStoreCategory.getUuid().equals(ALL_IDENTITIES_CATEGORY_UUID)) {
                dataStoreCategory.setParentCategory(ALL_CONNECTIONS_CATEGORY_UUID);
            }
        });
    }

    public Path getStorageDir() {
        return dir;
    }

    protected Path getStoresDir() {
        return dir.resolve("stores");
    }

    public Path getDataDir() {
        return dir.resolve("data");
    }

    public Path getIconsDir() {
        return dir.resolve("icons");
    }

    protected Path getCategoriesDir() {
        return dir.resolve("categories");
    }

    public void addListener(DataStorageListener l) {
        this.listeners.add(l);
    }

    public abstract void load();

    public abstract void saveAsync();

    public abstract void save(boolean dispose, boolean forceSync);

    public abstract boolean syncEnabled();

    public boolean shouldSync(DataStoreCategory category) {
        // Don't sync lone identities category
        if (category.getUuid().equals(SYNCED_IDENTITIES_CATEGORY_UUID)
                && getStoreEntries().stream().noneMatch(e -> {
                    var hierarchy = getCategoryParentHierarchy(getStoreCategory(e));
                    return hierarchy.stream().anyMatch(h -> h.getUuid().equals(SYNCED_IDENTITIES_CATEGORY_UUID));
                })) {
            return false;
        }

        if (!category.canShare()) {
            return false;
        }

        var config = getEffectiveCategoryConfig(category);
        return Boolean.TRUE.equals(config.getSync());
    }

    public boolean shouldSync(DataStoreEntry entry, boolean wasSynced) {
        if (!shouldSync(DataStorage.get()
                .getStoreCategoryIfPresent(entry.getCategoryUuid())
                .orElseThrow())) {
            return false;
        }

        DataStoreEntry c = entry;
        do {
            // We can't check for sharing of failed entries
            // Check if this entry was shared last time and was now made invalid
            if (c.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
                return wasSynced;
            }

            if (c.getStore() instanceof LocalStore && entry.getProvider().isSyncableFromLocalMachine()) {
                return true;
            }

            try {
                if (!c.getProvider().isSyncable(c)) {
                    return false;
                }
            } catch (Exception e) {
                return false;
            }
        } while ((c = getDefaultDisplayParent(c).orElse(null)) != null);
        return true;
    }

    public void refreshStoreEntries() {
        storeEntriesSet.forEach(dataStoreEntry -> {
            dataStoreEntry.refreshStore();
        });
    }

    public boolean refreshStoreEntriesEncryption() {
        // Update principals of the stores
        var change = storeEntriesSet.stream()
                .map(dataStoreEntry -> {
                    return dataStoreEntry.refreshStoreEncryption();
                })
                .anyMatch(b -> b);

        while (true) {
            // Update scope for dependent stores if needed, only possible after the first update has been done
            var followUpChange = storeEntriesSet.stream()
                    .map(dataStoreEntry -> {
                        return dataStoreEntry.refreshStoreEncryption();
                    })
                    .anyMatch(b -> b);
            if (!followUpChange) {
                break;
            }
        }

        return change;
    }

    public void carryOverEntryMetadata(DataStoreEntry entry, DataStoreEntry newEntry) {
        newEntry.created = entry.getCreated();

        var icon = entry.getIcon();
        if (icon != null && newEntry.getIcon() == null) {
            newEntry.setIcon(icon, true);
        }

        var orderIndex = entry.getOrderIndex();
        if (newEntry.getOrderIndex() == 0.0) {
            newEntry.setOrderIndex(orderIndex);
        }

        if (entry.getColor() != null && newEntry.getColor() == null) {
            newEntry.setColor(entry.getColor());
        }

        if (entry.getNotes() != null && newEntry.getNotes() == null) {
            newEntry.setNotes(entry.getNotes());
        }

        if (entry.isPinToTop() && !newEntry.isPinToTop()) {
            newEntry.setPinToTop(true);
        }

        if (!entry.getTags().isEmpty() && newEntry.getTags().isEmpty()) {
            newEntry.getTags().addAll(entry.getTags());
        }

        if (entry.getBreakOutCategory() != null && newEntry.getBreakOutCategory() == null && entry.getCategoryUuid().equals(newEntry.getCategoryUuid())) {
            getStoreCategoryIfPresent(entry.getBreakOutCategory()).ifPresent(newEntry::setBreakOutCategory);
        }
    }

    public void updateEntry(DataStoreEntry entry, DataStoreEntry newEntry) {
        updateEntry(entry, newEntry, true);
    }

    public void updateEntry(DataStoreEntry entry, DataStoreEntry newEntry, boolean modified) {
        var state = entry.getStorePersistentState();
        var nState = newEntry.getStorePersistentState();
        // If the store type changed, the old state is of a different class and can't be merged
        if (state != null && nState != null && state.getClass() == nState.getClass()) {
            // An edited entry starts out with the default state, which carries no information
            // and would otherwise overwrite discovered values in the merge
            var isDefault = newEntry.getStore() instanceof StatefulDataStore<?> sds
                    && nState.equals(sds.createDefaultState());
            var updatedState = isDefault ? state : state.mergeCopy(nState);
            newEntry.setStorePersistentState(updatedState);
        }

        var syntheticParent = getSyntheticParent(newEntry);
        if (syntheticParent.isPresent()) {
            addStoreEntryIfNotPresent(syntheticParent.get());
        }

        var oldParent = getDefaultDisplayParent(entry);
        var newParent = getDefaultDisplayParent(newEntry);
        var sameParent = Objects.equals(oldParent, newParent);

        finalizeWithDependencies(entry);

        var flatChildren = getStoreChildren(entry);
        var children = getDeepStoreChildren(entry);
        if (!sameParent) {
            var toRemove = Stream.concat(Stream.of(entry), children.stream()).toArray(DataStoreEntry[]::new);
            listeners.forEach(storageListener -> storageListener.onStoreRemove(toRemove));
        }

        var categoryChanged = !entry.getCategoryUuid().equals(newEntry.getCategoryUuid());

        if (entry.getStore() != null && newEntry.getStore() != null && newEntry.getStore() != entry.getStore()) {
            synchronized (storeMoveCache) {
                storeMoveCache.put(entry.getStore(), newEntry.getStore());
            }
        }
        entry.applyChanges(newEntry, modified);
        removeFromStoreLookupCaches(entry);

        synchronized (storeDependencyCache) {
            storeDependencyCache.clear();
        }

        if (!sameParent) {
            if (oldParent.isPresent()) {
                oldParent.get().setChildrenCache(null);
            }
            if (newParent.isPresent()) {
                newParent.get().setChildrenCache(null);
                newParent.get().setExpanded(true);
            }
            var toAdd = Stream.concat(Stream.of(entry), children.stream()).toArray(DataStoreEntry[]::new);
            listeners.forEach(storageListener -> storageListener.onStoreAdd(toAdd));
        }

        if (categoryChanged) {
            listeners.forEach(storageListener -> storageListener.onCategoryListUpdate());
            listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
        }

        entry.setChildrenCache(null);
        var newFlatChildren = getStoreChildren(entry);
        if (!flatChildren.equals(newFlatChildren)) {
            listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
            if (!newFlatChildren.isEmpty()) {
                entry.setExpanded(true);
            }
        }

        var childrenToUpdate = new HashSet<>(flatChildren);
        childrenToUpdate.addAll(newFlatChildren);
        for (DataStoreEntry c : childrenToUpdate) {
            c.notifyUpdate(false, false);
        }

        SecretManager.moveReferences(newEntry.getUuid(), entry.getUuid());

        refreshStoreEntries();
        saveAsync();
    }

    public boolean isInLocalIdentities(DataStoreEntry entry) {
        var cat = DataStorage.get()
                .getStoreCategoryIfPresent(entry.getCategoryUuid())
                .orElseThrow();
        var inLocal = DataStorage.get().getCategoryParentHierarchy(cat).stream()
                .anyMatch(dataStoreCategory ->
                        dataStoreCategory.getUuid().equals(DataStorage.LOCAL_IDENTITIES_CATEGORY_UUID));
        return inLocal;
    }

    public boolean isInSyncedIdentities(DataStoreEntry entry) {
        var cat = DataStorage.get()
                .getStoreCategoryIfPresent(entry.getCategoryUuid())
                .orElseThrow();
        var inSynced = DataStorage.get().getCategoryParentHierarchy(cat).stream()
                .anyMatch(dataStoreCategory ->
                        dataStoreCategory.getUuid().equals(DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID));
        return inSynced;
    }

    public void finalizeWithDependencies(DataStoreEntry entry) {
        var otherToFinalize = new ArrayList<DataStoreEntry>();
        synchronized (storeDependencyCache) {
            for (DataStoreEntry other : getStoreEntries()) {
                var cached = storeDependencyCache.computeIfAbsent(other, this::getDependencies);
                if (cached.contains(entry.ref())) {
                    otherToFinalize.add(other);
                }
            }
        }

        for (DataStoreEntry other : otherToFinalize) {
            other.finalizeEntry();
            SecretManager.clearAll(other.getUuid());
        }

        entry.finalizeEntry();
        SecretManager.clearAll(entry.getUuid());
    }

    public Set<DataStoreEntryRef<?>> getDependencies(DataStoreEntry entry) {
        return getDependencies(entry, new HashSet<>());
    }

    private Set<DataStoreEntryRef<?>> getDependencies(DataStoreEntry entry, Set<DataStoreEntryRef<?>> visited) {
        var l = new HashSet<DataStoreEntryRef<?>>();

        var store = entry.getStore();
        if (store == null) {
            return l;
        }

        var deps = store.getDependencies();
        visited.add(entry.ref());
        l.addAll(deps);
        for (DataStoreEntryRef<?> dep : deps) {
            if (!visited.contains(dep)) {
                visited.add(dep);
                l.addAll(getDependencies(dep.get(), visited));
            }
        }

        l.remove(entry.ref());

        return l;
    }

    public void checkNoDependencyCycle(DataStoreEntry entry) throws ValidationException {
        checkNoDependencyCycle(entry.getStore(), entry);
    }

    // The store does not have to be applied yet to the entries that it is going to be used for
    public void checkNoDependencyCycle(DataStore store, DataStoreEntry... entries) throws ValidationException {
        var path = findDependencyCycle(store, entries);
        if (path.isEmpty()) {
            return;
        }

        var chain = Stream.concat(Stream.of(path.getLast()), path.stream())
                .map(e -> e.getName())
                .collect(Collectors.joining(" -> "));
        throw new ValidationException(AppI18n.get("circularReference", chain));
    }

    public boolean hasDependencyCycle(DataStore store, DataStoreEntry... entries) {
        return !findDependencyCycle(store, entries).isEmpty();
    }

    private List<DataStoreEntry> findDependencyCycle(DataStore store, DataStoreEntry... entries) {
        var path = new ArrayList<DataStoreEntry>();
        if (store == null) {
            return path;
        }

        var targets = Arrays.stream(entries).filter(Objects::nonNull).collect(Collectors.toSet());
        findDependencyPath(store, targets, new HashSet<>(), path);
        return path;
    }

    private boolean findDependencyPath(
            DataStore store, Set<DataStoreEntry> targets, Set<DataStoreEntry> visited, List<DataStoreEntry> path) {
        for (DataStoreEntryRef<?> dep : store.getDependencies()) {
            var entry = dep.get();
            if (targets.contains(entry)) {
                path.add(entry);
                return true;
            }

            if (!visited.add(entry) || entry.getStore() == null) {
                continue;
            }

            path.add(entry);
            if (findDependencyPath(entry.getStore(), targets, visited, path)) {
                return true;
            }
            path.removeLast();
        }
        return false;
    }

    public void updateEntryStore(DataStoreEntry entry, DataStore store) {
        if (entry.getStore() == store) {
            return;
        }

        finalizeWithDependencies(entry);
        if (entry.getStore() != null && store != null  && entry.getStore() != store) {
            synchronized (storeMoveCache) {
                storeMoveCache.put(entry.getStore(), store);
            }
        }
        var wasOnCycle = hasDependencyCycle(entry.getStore(), entry);
        var oldParent = getDefaultDisplayParent(entry);
        entry.setStoreInternal(store, false);
        removeFromStoreLookupCaches(entry);

        synchronized (storeDependencyCache) {
            storeDependencyCache.clear();
        }

        var syntheticParent = getSyntheticParent(entry);
        if (syntheticParent.isPresent()) {
            addStoreEntryIfNotPresent(syntheticParent.get());
        }

        if (storeEntries.containsKey(entry)) {
            // Forming or breaking a cycle changes the validity of the other entries on it
            if (wasOnCycle || hasDependencyCycle(store, entry)) {
                refreshStoreEntries();
            }

            var newParent = getDefaultDisplayParent(entry);
            if (!oldParent.equals(newParent)) {
                oldParent.ifPresent(p -> p.setChildrenCache(null));
                newParent.ifPresent(p -> p.setChildrenCache(null));
                listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
            }

            saveAsync();
        }
    }

    public void updateCategoryConfig(DataStoreCategory category, DataStoreCategoryConfig config) {
        if (category.setConfig(config)) {
            // Update git remote if needed
            saveAsync();
        }
    }

    public DataStoreCategory breakOutCategory(DataStoreEntry entry) {
        if (!(entry.getStore() instanceof FixedHierarchyStore) && !(entry.getStore() instanceof GroupStore<?>)) {
            return null;
        }

        var cat = getStoreCategory(entry);
        var breakOut = DataStoreCategory.createNew(cat.getUuid(), entry.getName());
        addStoreCategory(breakOut);
        entry.setBreakOutCategory(breakOut);
        entry.setExpanded(true);

        var children = getDeepStoreChildren(entry);
        var childrenToKeep = new HashSet<DataStoreEntry>();
        children.forEach(c -> {
            if (c.getBreakOutCategory() != null) {
                childrenToKeep.addAll(getDeepStoreChildren(c));
                childrenToKeep.add(c);
            }
        });
        children.forEach(child -> {
            if (!childrenToKeep.contains(child)) {
                child.setCategoryUuid(breakOut.getUuid());
            }
        });
        entry.setCategoryUuid(breakOut.getUuid());

        var categoriesToMove = new ArrayList<DataStoreCategory>();
        children.forEach(child -> {
            if (child.getBreakOutCategory() != null) {
                var childBreakOut = getStoreCategoryIfPresent(child.getBreakOutCategory());
                if (childBreakOut.isPresent()
                        && childBreakOut.get().getParentCategory().equals(cat.getUuid())) {
                    categoriesToMove.add(childBreakOut.get());
                }
            }
        });
        categoriesToMove.forEach(toMove -> {
            toMove.setParentCategory(breakOut.getUuid());
        });

        listeners.forEach(storageListener -> storageListener.onCategoryListUpdate());
        listeners.forEach(storageListener -> storageListener.onStoreListUpdate());

        saveAsync();
        return breakOut;
    }

    public void mergeBreakOutCategory(DataStoreEntry entry) {
        if (entry.getBreakOutCategory() == null) {
            return;
        }

        var breakOut = getStoreCategoryIfPresent(entry.getBreakOutCategory());
        if (breakOut.isEmpty()) {
            entry.setBreakOutCategory(null);
            return;
        }

        var parent = getDefaultDisplayParent(entry).or(() -> getSyntheticParent(entry));
        if (parent.isEmpty()) {
            deleteStoreCategory(breakOut.get(), false, false);
            return;
        }

        var moveCategories = new ArrayList<DataStoreCategory>();
        var children = getDeepStoreChildren(entry);

        var childrenToKeep = new HashSet<DataStoreEntry>();
        children.forEach(c -> {
            if (c.getBreakOutCategory() != null) {
                childrenToKeep.addAll(getDeepStoreChildren(c));
                childrenToKeep.add(c);
            }
        });

        children.forEach(child -> {
            if (childrenToKeep.contains(child)) {
                var cbo = getStoreCategoryIfPresent(child.getBreakOutCategory());
                if (cbo.isPresent()
                        && cbo.get().getParentCategory().equals(breakOut.get().getUuid())) {
                    moveCategories.add(cbo.get());
                }
                return;
            }

            child.setCategoryUuid(parent.get().getCategoryUuid());
        });
        moveCategories.forEach(toMove -> {
            toMove.setParentCategory(parent.get().getCategoryUuid());
        });
        entry.setCategoryUuid(parent.get().getCategoryUuid());

        listeners.forEach(storageListener -> storageListener.onCategoryListUpdate());
        deleteStoreCategory(breakOut.get(), false, false);
        entry.setBreakOutCategory(null);
        listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
        saveAsync();
    }

    public void moveEntryToCategory(DataStoreEntry entry, DataStoreCategory newCategory) {
        if (newCategory.getUuid().equals(entry.getCategoryUuid())) {
            return;
        }

        var oldCat = getStoreCategoryIfPresent(entry.getCategoryUuid()).orElse(getDefaultConnectionsCategory());
        entry.setCategoryUuid(newCategory.getUuid());
        var children = getDeepStoreChildren(entry);
        children.forEach(child -> {
            if (!child.getCategoryUuid().equals(oldCat.getUuid())) {
                return;
            }

            child.setCategoryUuid(newCategory.getUuid());
        });
        listeners.forEach(storageListener -> storageListener.onCategoryListUpdate());
        listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
        saveAsync();
    }

    public void setPinToTop(DataStoreEntry entry, boolean value) {
        if (value) {
            var hasParent = getDefaultDisplayParent(entry).isPresent();
            if (!hasParent) {
                return;
            }
        }

        entry.setPinToTop(value);
        listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
        saveAsync();
    }

    public void moveCategoryToParent(DataStoreCategory cat, DataStoreCategory newParent) {
        if (newParent.getUuid().equals(cat.getUuid()) || newParent.getUuid().equals(cat.getParentCategory())) {
            return;
        }

        if (cat.getParentCategory() == null) {
            return;
        }

        if (getCategoryParentHierarchy(newParent).contains(cat)) {
            return;
        }

        cat.setParentCategory(newParent.getUuid());
        listeners.forEach(storageListener -> storageListener.onCategoryListUpdate());
        listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
        saveAsync();
    }

    public void setOrderIndex(DataStoreEntry entry, double index) {
        entry.setOrderIndex(index);
        listeners.forEach(storageListener -> storageListener.onStoreListUpdate());
        saveAsync();
    }

    @SneakyThrows
    public boolean refreshChildren(DataStoreEntry e) {
        return refreshChildren(e, false);
    }

    public boolean refreshChildrenOrThrow(DataStoreEntry e) throws Exception {
        return refreshChildren(e, true);
    }

    public abstract Optional<DataStoreEntry> getInaccessibleEntry(UUID uuid);

    public boolean refreshChildren(DataStoreEntry e, boolean throwOnFail) throws Exception {
        if (!(e.getStore() instanceof FixedHierarchyStore h)) {
            return false;
        }

        e.incrementBusyCounter();
        List<? extends DataStoreEntryRef<? extends FixedChildStore>> newChildren;
        try {
            List<? extends DataStoreEntryRef<? extends FixedChildStore>> l = h.listChildren();
            if (l != null) {
                newChildren = l.stream()
                        .filter(dataStoreEntryRef -> dataStoreEntryRef != null && dataStoreEntryRef.get() != null)
                        .toList();
            } else {
                newChildren = null;
            }
        } catch (Exception ex) {
            if (throwOnFail) {
                throw ex;
            } else {
                ErrorEventFactory.fromThrowable(ex).handle();
                return false;
            }
        } finally {
            e.decrementBusyCounter();
        }

        if (newChildren == null) {
            return false;
        }

        var oldChildren = getStoreChildren(e);
        var oldDeepChildren = getDeepStoreChildren(e);
        var toRemove = oldChildren.stream()
                .filter(oc -> {
                    var oid = getFixedChildId(oc);
                    if (oid.isEmpty()) {
                        return false;
                    }

                    return newChildren.stream()
                            .filter(nc -> getFixedChildId(nc.get()).isPresent())
                            .noneMatch(nc -> {
                                return getFixedChildId(nc.get()).getAsInt() == oid.getAsInt();
                            });
                })
                .toList();
        var toAdd = newChildren.stream()
                .filter(nc -> {
                    var nid = getFixedChildId(nc.get());
                    // These can't be automatically generated
                    if (nid.isEmpty()) {
                        return false;
                    }

                    return oldDeepChildren.stream()
                            .filter(oc -> oc.getStore() instanceof FixedChildStore)
                            .filter(oc -> getFixedChildId(oc).isPresent())
                            .noneMatch(oc -> {
                                return getFixedChildId(oc).getAsInt() == nid.getAsInt();
                            });
                })
                .toList();
        var toUpdate = new ArrayList<>(oldDeepChildren.stream()
                .map(oc -> {
                    var oid = getFixedChildId(oc);
                    if (oid.isEmpty()) {
                        return new Pair<DataStoreEntry, DataStoreEntryRef<? extends FixedChildStore>>(oc, null);
                    }

                    var found = newChildren.stream()
                            .filter(nc -> getFixedChildId(nc.get()).isPresent())
                            .filter(nc -> getFixedChildId(nc.get()).getAsInt() == oid.getAsInt())
                            .findFirst()
                            .orElse(null);
                    return new Pair<DataStoreEntry, DataStoreEntryRef<? extends FixedChildStore>>(oc, found);
                })
                .filter(en -> en.getValue() != null)
                .toList());

        toUpdate.removeIf(pair -> {
            // Children classes might not be the same, the same goes for state classes
            // This can happen when there are multiple child classes and the ids got switched around
            var storeClassMatch = pair.getKey()
                    .getStore()
                    .getClass()
                    .equals(pair.getValue().get().getStore().getClass());
            if (!storeClassMatch) {
                return true;
            }

            DataStore merged = ((FixedChildStore) pair.getKey().getStore())
                    .merge(pair.getValue().getStore().asNeeded());
            var mergedStoreChanged =
                    merged != null && !merged.equals(pair.getKey().getStore());

            var nameChanged =
                    shouldUpdateChildrenStoreName(pair.getKey(), pair.getValue().get());

            if (pair.getKey().getStorePersistentState() == null
                    || pair.getValue().get().getStorePersistentState() == null) {
                return !mergedStoreChanged && !nameChanged;
            }

            var stateClassMatch = pair.getKey()
                    .getStorePersistentState()
                    .getClass()
                    .equals(pair.getValue().get().getStorePersistentState().getClass());
            if (!stateClassMatch) {
                return true;
            }

            var stateChange = !pair.getKey()
                    .getStorePersistentState()
                    .equals(pair.getValue().get().getStorePersistentState());
            return !mergedStoreChanged && !stateChange && !nameChanged;
        });

        if (toRemove.isEmpty() && toAdd.isEmpty() && toUpdate.isEmpty()) {
            e.getProvider().onChildrenRefresh(e);
            oldChildren.forEach(oe -> oe.getProvider().onParentRefresh(oe));
            return false;
        }

        if (!newChildren.isEmpty() && (!toAdd.isEmpty() || !toRemove.isEmpty())) {
            e.setExpanded(true);
        }
        var shouldTriggerSave = new AtomicBoolean(!toRemove.isEmpty() || !toAdd.isEmpty());
        toAdd.reversed().forEach(nc -> {
            ThreadHelper.sleep(1);
            // Update after parent entry
            nc.get().notifyUpdate(false, true);
        });

        if (h.removeLeftovers()) {
            deleteWithChildren(toRemove.toArray(DataStoreEntry[]::new));
        }
        if (e.getBreakOutCategory() != null) {
            toAdd.forEach(nc -> nc.get().setCategoryUuid(e.getBreakOutCategory()));
        }
        addStoreEntriesIfNotPresent(
                toAdd.reversed().stream().map(DataStoreEntryRef::get).toArray(DataStoreEntry[]::new));
        toUpdate.forEach(pair -> {
            if (shouldUpdateChildrenStoreName(pair.getKey(), pair.getValue().get())) {
                pair.getKey()
                        .setName(getNameableStoreName(pair.getValue().get())
                                .orElse(pair.getKey().getName()));
                shouldTriggerSave.set(true);
            }

            DataStore merged = ((FixedChildStore) pair.getKey().getStore())
                    .merge(pair.getValue().getStore().asNeeded());
            if (merged != null && !merged.equals(pair.getKey().getStore())) {
                pair.getKey().setStoreInternal(merged, false);
                shouldTriggerSave.set(true);
            }

            var s = pair.getKey().getStorePersistentState();
            // We might not be a stateful store
            if (s != null) {
                var mergedState = s.mergeCopy(pair.getValue().get().getStorePersistentState());
                pair.getKey().setStorePersistentState(mergedState);
            }

            if (pair.getKey().getOrderIndex() == 0 && pair.getValue().get().getOrderIndex() != 0) {
                pair.getKey().setOrderIndex(pair.getValue().get().getOrderIndex());
                shouldTriggerSave.set(true);
            }
        });
        e.getProvider().onChildrenRefresh(e);
        refreshStoreEntries();
        if (shouldTriggerSave.get()) {
            saveAsync();
        }
        toAdd.forEach(
                dataStoreEntryRef -> dataStoreEntryRef.get().getProvider().onParentRefresh(dataStoreEntryRef.get()));
        toUpdate.forEach(dataStoreEntryRef ->
                dataStoreEntryRef.getKey().getProvider().onParentRefresh(dataStoreEntryRef.getKey()));
        return !newChildren.isEmpty();
    }

    private boolean shouldUpdateChildrenStoreName(DataStoreEntry o, DataStoreEntry n) {
        var oldName = getNameableStoreName(o);
        if (oldName.isEmpty()) {
            return false;
        }

        var isCustom = !o.getName().equals(oldName.get());
        if (isCustom) {
            return false;
        }

        var newName = getNameableStoreName(n);
        if (newName.isEmpty()) {
            return false;
        }
        return !o.getName().equals(newName.get());
    }

    private Optional<String> getNameableStoreName(DataStoreEntry o) {
        if (!(o.getStore() instanceof NameableStore nameable)) {
            return Optional.empty();
        }

        try {
            return Optional.ofNullable(nameable.getName());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private OptionalInt getFixedChildId(DataStoreEntry entry) {
        if (!(entry.getStore() instanceof FixedChildStore f)) {
            return OptionalInt.empty();
        }

        try {
            return f.getFixedId();
        } catch (Throwable t) {
            return OptionalInt.empty();
        }
    }

    public void deleteWithChildren(DataStoreEntry... entries) {
        List<DataStoreEntry> toDelete = Arrays.stream(entries)
                .flatMap(entry -> {
                    var c = getDeepStoreChildren(entry);
                    c.add(entry);
                    return c.stream();
                })
                .filter(entry -> !entry.getUuid().equals(LOCAL_ID))
                .toList();
        if (toDelete.isEmpty()) {
            return;
        }

        this.listeners.forEach(l -> l.onStoreRemove(toDelete.toArray(DataStoreEntry[]::new)));

        for (var td : toDelete) {
            finalizeWithDependencies(td);
            this.storeEntriesSet.remove(td);
            removeFromStoreLookupCaches(td);
            synchronized (storeDependencyCache) {
                storeDependencyCache.remove(td);
            }
            var parent = getDefaultDisplayParent(td);
            parent.ifPresent(p -> p.setChildrenCache(null));
            deleteStoreEntryFromDisk(td);
        }

        this.listeners.forEach(l -> l.onStoreRemove(toDelete.toArray(DataStoreEntry[]::new)));
        refreshStoreEntries();
        saveAsync();
    }

    public void addStoreCategory(@NonNull DataStoreCategory cat) {
        cat.setDirectory(getCategoriesDir().resolve(cat.getUuid().toString()));
        if (cat.getOrderIndex() == 0.0) {
            cat.setOrderIndex(DataStorage.get().getNextOrderIndex());
        }
        this.storeCategories.add(cat);
        saveAsync();

        this.listeners.forEach(l -> l.onCategoryAdd(cat));
    }

    public void addStoreEntryInProgress(@NonNull DataStoreEntry e) {
        // Due to the uuid equality of entries, using multiple variants of the same
        // entry with a different store wouldn't update properly if we don't remove it first
        this.storeEntriesInProgress.remove(e);

        this.storeEntriesInProgress.put(e, e);
    }

    public void removeStoreEntryInProgress(@NonNull DataStoreEntry e) {
        this.storeEntriesInProgress.remove(e);
    }

    public DataStoreEntry addStoreEntryIfNotPresent(@NonNull DataStoreEntry e) {
        var found = storeEntries.get(e);
        if (found != null) {
            return found;
        }

        if (getStoreCategoryIfPresent(e.getCategoryUuid()).isEmpty()) {
            e.setCategoryUuid(DEFAULT_CATEGORY_UUID);
        }

        var syntheticParent = getSyntheticParent(e);
        if (syntheticParent.isPresent()) {
            addStoreEntryIfNotPresent(syntheticParent.get());
        }

        var displayParent = syntheticParent.or(() -> getDefaultDisplayParent(e));
        if (displayParent.isPresent()) {
            displayParent.get().setExpanded(true);
            e.setCategoryUuid(displayParent.get().getCategoryUuid());
        }

        e.setDirectory(getStoresDir().resolve(e.getUuid().toString()));
        if (e.getOrderIndex() == 0.0) {
            e.setOrderIndex(getNextOrderIndex());
        }
        this.storeEntries.put(e, e);
        displayParent.ifPresent(p -> {
            p.setChildrenCache(null);
        });
        saveAsync();

        this.listeners.forEach(l -> l.onStoreAdd(e));
        e.refreshStore();
        return e;
    }

    public void addStoreEntriesIfNotPresent(@NonNull DataStoreEntry... es) {
        if (es.length == 0) {
            return;
        }

        var toAdd = Arrays.stream(es)
                .filter(e -> {
                    if (storeEntriesSet.contains(e)
                            || getStoreEntryIfPresent(e.getStore(), false).isPresent()) {
                        return false;
                    }
                    return true;
                })
                .toList();
        for (DataStoreEntry e : toAdd) {
            var syntheticParent = getSyntheticParent(e);
            if (syntheticParent.isPresent()) {
                addStoreEntryIfNotPresent(syntheticParent.get());
            }

            var displayParent = syntheticParent.or(() -> getDefaultDisplayParent(e));
            if (displayParent.isPresent()
                    && (displayParent.get().getBreakOutCategory() == null
                            || getStoreCategoryIfPresent(displayParent.get().getBreakOutCategory())
                                    .isEmpty())) {
                displayParent.get().setExpanded(true);
                e.setCategoryUuid(displayParent.get().getCategoryUuid());
            }

            e.setDirectory(getStoresDir().resolve(e.getUuid().toString()));
            if (e.getOrderIndex() == 0.0) {
                e.setOrderIndex(getNextOrderIndex());
            }
            this.storeEntries.put(e, e);
            displayParent.ifPresent(p -> {
                p.setChildrenCache(null);
            });
        }
        for (DataStoreEntry e : toAdd) {
            e.refreshStore();
        }

        // Retain ordering
        toAdd.reversed().forEach(e -> {
            ThreadHelper.sleep(1);
            e.notifyUpdate(false, true);
        });

        this.listeners.forEach(l -> l.onStoreAdd(toAdd.toArray(DataStoreEntry[]::new)));
        saveAsync();
    }

    public DataStoreEntry addStoreIfNotPresent(@NonNull String name, DataStore store) {
        return addStoreIfNotPresent(null, name, store);
    }

    public DataStoreEntry addStoreIfNotPresent(DataStoreEntry related, @NonNull String name, DataStore store) {
        var f = getStoreEntryIfPresent(store, false);
        if (f.isPresent()) {
            return f.get();
        }

        var category = getTargetCategory(
                DataStoreProvider.byStore(store), store, related != null ? related.getCategoryUuid() : null);
        var e = DataStoreEntry.createNew(UUID.randomUUID(), category.getUuid(), name, store);
        addStoreEntryIfNotPresent(e);
        return e;
    }

    public void deleteStoreEntry(@NonNull DataStoreEntry entry) {
        if (entry.getUuid().equals(LOCAL_ID)) {
            return;
        }

        finalizeWithDependencies(entry);
        this.storeEntries.remove(entry);
        removeFromStoreLookupCaches(entry);
        getDefaultDisplayParent(entry).ifPresent(p -> p.setChildrenCache(null));
        deleteStoreEntryFromDisk(entry);
        this.listeners.forEach(l -> l.onStoreRemove(entry));
        refreshStoreEntries();
        saveAsync();
    }

    public boolean canCreateStoreCategoryWithin(@NonNull DataStoreCategory cat) {
        return !cat.getUuid().equals(ALL_IDENTITIES_CATEGORY_UUID);
    }

    public boolean canDeleteStoreCategory(@NonNull DataStoreCategory cat) {
        if (cat.getParentCategory() == null) {
            return false;
        }

        if (cat.getUuid().equals(DEFAULT_CATEGORY_UUID)
                || cat.getUuid().equals(LOCAL_IDENTITIES_CATEGORY_UUID)
                || cat.getUuid().equals(CUSTOM_SCRIPTS_CATEGORY_UUID)
                || cat.getUuid().equals(SYNCED_IDENTITIES_CATEGORY_UUID)
                || cat.getUuid().equals(SCRIPT_SOURCES_CATEGORY_UUID)) {
            return false;
        }

        return true;
    }

    public boolean canMoveStoreCategory(@NonNull DataStoreCategory cat) {
        return canDeleteStoreCategory(cat);
    }

    public void deleteStoreCategory(@NonNull DataStoreCategory cat, boolean deleteChildren, boolean deleteEntries) {
        if (!canDeleteStoreCategory(cat)) {
            return;
        }

        // There is no proper fallback for these cases
        if (cat.getParentCategory().equals(ALL_SCRIPTS_CATEGORY_UUID)
                || cat.getParentCategory().equals(ALL_IDENTITIES_CATEGORY_UUID)) {
            deleteEntries = true;
        }

        var toDelete = new ArrayList<DataStoreCategory>();
        if (deleteChildren) {
            for (DataStoreCategory other : getStoreCategories()) {
                var hierarchy = getCategoryParentHierarchy(other);
                if (hierarchy.contains(cat)) {
                    toDelete.add(other);
                }
            }
        } else {
            toDelete.add(cat);
            for (DataStoreCategory other : getStoreCategories()) {
                if (cat.getUuid().equals(other.getParentCategory())) {
                    other.setParentCategory(cat.getParentCategory());
                }
            }
        }

        // Delete bottom ones first, then move up
        toDelete.sort(Comparator.<DataStoreCategory>comparingInt(delCat -> getCategoryParentHierarchy(delCat).size()).reversed());

        for (DataStoreCategory delCat : toDelete) {
            if (deleteEntries) {
                var toDeleteEntries = new ArrayList<DataStoreEntry>();
                for (DataStoreEntry entry : storeEntriesSet) {
                    if (getStoreCategory(entry).equals(delCat)) {
                        toDeleteEntries.add(entry);
                    }
                }
                deleteWithChildren(toDeleteEntries.toArray(DataStoreEntry[]::new));
            } else {
                storeEntriesSet.forEach(entry -> {
                    if (entry.getCategoryUuid().equals(delCat.getUuid())) {
                        entry.setCategoryUuid(getFallbackCategory(delCat).getUuid());
                    }
                });
            }

            storeCategories.remove(delCat);
            this.listeners.forEach(l -> l.onCategoryRemove(delCat));
            deleteStoreCategoryFromDisk(delCat);
        }

        if (!deleteChildren) {
            listeners.forEach(storageListener -> storageListener.onCategoryListUpdate());
        }
        saveAsync();
    }

    protected abstract void deleteStoreEntryFromDisk(DataStoreEntry entry);

    protected abstract void deleteStoreCategoryFromDisk(DataStoreCategory cat);

    private DataStoreCategory getFallbackCategory(DataStoreCategory cat) {
        var parent = getStoreCategoryIfPresent(cat.getParentCategory()).orElse(null);
        if (parent != null && parent.getParentCategory() != null) {
            return parent;
        }

        return getStoreCategoryIfPresent(DEFAULT_CATEGORY_UUID).orElseThrow();
    }

    // Get operations

    public boolean isPotentialRootEntry(DataStoreEntry entry) {
        if (entry.isPinToTop()) {
            return true;
        }

        var parent = getDefaultDisplayParent(entry);
        var noParent = parent.isEmpty();
        if (noParent) {
            return true;
        }

        var parentCat = getStoreCategoryIfPresent(parent.get().getCategoryUuid());
        if (parentCat.isEmpty()) {
            return true;
        }

        if (!parentCat.get().getUuid().equals(entry.getCategoryUuid())) {
            return true;
        }

        var loop = isParentLoop(entry);
        return loop;
    }

    public boolean isRootEntry(DataStoreEntry entry, DataStoreCategory current) {
        if (entry.isPinToTop()) {
            return true;
        }

        var parent = getDefaultDisplayParent(entry);
        var noParent = parent.isEmpty();
        if (noParent) {
            return true;
        }

        var parentCat = getStoreCategoryIfPresent(parent.get().getCategoryUuid());
        if (parentCat.isEmpty()) {
            return true;
        }

        var parentCatHierarchy = getCategoryParentHierarchy(parentCat.get());
        var cat = getStoreCategoryIfPresent(entry.getCategoryUuid());
        if (cat.isEmpty()) {
            return true;
        }

        var catHierarchy = getCategoryParentHierarchy(cat.get());

        var currentContainsBoth = catHierarchy.contains(current) && parentCatHierarchy.contains(current);
        if (currentContainsBoth) {
            return false;
        }

        var diffParentCategoryHierarchy = !catHierarchy.contains(parentCat.get());
        if (diffParentCategoryHierarchy) {
            return true;
        }

        var subParent = catHierarchy.indexOf(current) > catHierarchy.indexOf(parentCat.get());
        if (subParent) {
            return true;
        }

        var loop = isParentLoop(entry);
        return loop;
    }

    private boolean isParentLoop(DataStoreEntry entry) {
        var es = new HashSet<DataStoreEntry>();

        DataStoreEntry current = entry;
        while ((current = getDefaultDisplayParent(current).orElse(null)) != null) {
            if (es.contains(current)) {
                return true;
            }

            es.add(current);
        }

        return false;
    }

    public boolean getEffectiveReadOnlyState(DataStoreEntry entry) {
        var cat = getStoreCategoryIfPresent(entry.getCategoryUuid());
        if (cat.isEmpty()) {
            return false;
        }

        if (entry.isTemplate()) {
            return true;
        }

        return false;
    }

    public boolean requiresChangeConfirmation(DataStoreEntry entry) {
        var cat = getStoreCategoryIfPresent(entry.getCategoryUuid());
        return cat.isPresent() && requiresChangeConfirmation(cat.get());
    }

    public boolean requiresChangeConfirmation(DataStoreCategory category) {
        return Boolean.TRUE.equals(getEffectiveCategoryConfig(category).getConfirmAllConfigurationChanges());
    }

    public DataStoreColor getEffectiveColor(DataStoreEntry entry) {
        var cat = getStoreCategoryIfPresent(entry.getCategoryUuid());
        if (cat.isEmpty()) {
            return null;
        }

        var root = getRootForEntry(entry, cat.get());
        if (root.getColor() != null) {
            return root.getColor();
        }

        var catConfig = getEffectiveCategoryConfig(cat.get());
        return catConfig.getColor();
    }

    public DataStoreEntry getRootForEntry(DataStoreEntry entry, DataStoreCategory cat) {
        if (entry == null) {
            return null;
        }

        if (isRootEntry(entry, cat)) {
            return entry;
        }

        var current = entry;
        var visited = new HashSet<DataStoreEntry>();
        visited.add(current);
        Optional<DataStoreEntry> parent;
        while ((parent = getDefaultDisplayParent(current)).isPresent()) {
            if (!visited.add(parent.get())) {
                break;
            }

            current = parent.get();
            if (isRootEntry(current, cat)) {
                break;
            }
        }

        return current;
    }

    public Optional<DataStoreEntry> getSyntheticParent(DataStoreEntry entry) {
        if (entry.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
            return Optional.empty();
        }

        try {
            var provider = entry.getProvider();
            var ref = provider.getSyntheticParent(entry);
            return Optional.ofNullable(ref != null ? ref.get() : null);
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    public Optional<DataStoreEntry> getDefaultDisplayParent(DataStoreEntry entry) {
        if (entry.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
            return Optional.empty();
        }

        try {
            var provider = entry.getProvider();
            var ref = provider.getDisplayParent(entry);
            return Optional.ofNullable(ref != null && storeEntries.get(ref.get()) != null ? ref.get() : null);
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    public SequencedSet<DataStoreEntry> getDeepStoreChildren(DataStoreEntry entry) {
        var set = new LinkedHashSet<DataStoreEntry>();
        getDeepStoreChildren(entry, set);
        return set;
    }

    private void getDeepStoreChildren(DataStoreEntry entry, Set<DataStoreEntry> current) {
        getStoreChildren(entry).forEach(c -> {
            var added = current.add(c);
            // Guard against loop
            if (added) {
                getDeepStoreChildren(c, current);
            }
        });
    }

    public Set<DataStoreEntry> getStoreChildren(DataStoreEntry entry) {
        if (entry.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
            return Set.of();
        }

        if (entry.getChildrenCache() != null) {
            return entry.getChildrenCache();
        }

        var entries = getStoreEntries();
        if (!entries.contains(entry)) {
            return Set.of();
        }

        var children = entries.stream()
                .filter(other -> {
                    if (other.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
                        return false;
                    }

                    var parent = getDefaultDisplayParent(other);
                    return parent.isPresent() && parent.get().equals(entry) && !isParentLoop(entry);
                })
                .collect(Collectors.toSet());

        // Don't build caches too early to prevent wrong caches
        if (entriesAvailable) {
            entry.setChildrenCache(children);
        }

        return children;
    }

    public List<DataStoreCategory> getCategoryParentHierarchy(DataStoreCategory cat) {
        var es = new ArrayList<DataStoreCategory>();
        es.add(cat);

        DataStoreCategory current = cat;
        while ((current = getStoreCategoryIfPresent(current.getParentCategory()).orElse(null)) != null) {
            if (es.contains(current)) {
                break;
            }

            es.addFirst(current);
        }

        return es;
    }

    public List<DataStoreEntry> getStoreParentHierarchy(DataStoreEntry entry) {
        var es = new ArrayList<DataStoreEntry>();
        es.add(entry);

        DataStoreEntry current = entry;
        while ((current = getDefaultDisplayParent(current).orElse(null)) != null) {
            if (es.contains(current)) {
                break;
            }

            es.addFirst(current);
        }

        return es;
    }

    public StorePath getStorePath(DataStoreEntry entry) {
        return StorePath.create(getStoreParentHierarchy(entry).stream()
                .map(e -> e.getName().toLowerCase(Locale.ROOT).replaceAll("/", "_"))
                .toArray(String[]::new));
    }

    public StorePath getStorePath(DataStoreCategory entry) {
        return StorePath.create(getCategoryParentHierarchy(entry).stream()
                .map(e -> e.getName().toLowerCase(Locale.ROOT).replaceAll("/", "_"))
                .toArray(String[]::new));
    }

    public Optional<DataStoreEntry> getStoreEntryInProgressIfPresent(@NonNull DataStore store) {
        var found = storeEntriesInProgress.keySet().stream()
                .filter(n -> n.getStore() == store)
                .findFirst();
        if (found.isPresent()) {
            return found;
        }

        DataStore moved;
        synchronized (storeMoveCache) {
            moved = storeMoveCache.get(store);
        }
        if (moved != null) {
            return getStoreEntryInProgressIfPresent(moved);
        }

        return Optional.empty();
    }

    protected void removeFromStoreLookupCaches(DataStoreEntry entry) {
        // Remove by value as the cached keys might be older store instances of the entry
        synchronized (identityStoreEntryMapCache) {
            identityStoreEntryMapCache.values().removeIf(e -> e.equals(entry));
        }
        synchronized (storeEntryMapCache) {
            storeEntryMapCache.values().removeIf(e -> e.equals(entry));
        }
        storeEntryUuidCache.remove(entry.getUuid());
    }

    public Optional<DataStoreEntry> getStoreEntryIfPresent(@NonNull DataStore store, boolean identityOnly) {
        if (identityOnly) {
            synchronized (identityStoreEntryMapCache) {
                var found = identityStoreEntryMapCache.get(store);
                if (found != null) {
                    return Optional.of(found);
                }
            }
        } else {
            synchronized (storeEntryMapCache) {
                var found = storeEntryMapCache.get(store);
                if (found != null) {
                    return Optional.of(found);
                }
            }
        }

        DataStore moved;
        synchronized (storeMoveCache) {
            moved = storeMoveCache.get(store);
        }
        if (moved != null) {
            return getStoreEntryIfPresent(moved, identityOnly);
        }

        var found = storeEntriesSet.stream()
                .filter(n -> n.getStore() == store
                        || (!identityOnly
                                && (n.getStore() != null
                                        && Objects.equals(
                                                store.getClass(), n.getStore().getClass())
                                        && store.equals(n.getStore()))))
                .findFirst();
        if (found.isPresent()) {
            if (identityOnly) {
                synchronized (identityStoreEntryMapCache) {
                    identityStoreEntryMapCache.put(store, found.get());
                }
            } else {
                synchronized (storeEntryMapCache) {
                    storeEntryMapCache.put(store, found.get());
                }
            }
        }
        return found;
    }

    public DataStoreCategory getRootCategory(DataStoreCategory category) {
        var hierarchy = getCategoryParentHierarchy(category);
        return hierarchy.getFirst();
    }

    public DataStoreCategory getTargetCategory(DataStoreProvider provider, DataStore store, UUID baseCategory) {
        var targetCategory = baseCategory != null ? baseCategory : selectedCategory.getUuid();
        var rootCategory = getRootCategory(
                getStoreCategoryIfPresent(targetCategory).orElse(getAllConnectionsCategory()));

        // Don't put it in the wrong root category
        if (provider != null
                && provider.getCreationCategory() != null
                && !provider.getCreationCategory().getCategory().equals(rootCategory.getUuid())) {
            targetCategory = provider.getCreationCategory().getCategory();
        }

        // Don't use the all connections category
        if (targetCategory.equals(getAllConnectionsCategory().getUuid())) {
            targetCategory = getDefaultConnectionsCategory().getUuid();
        }

        // Don't use the all scripts category
        if (targetCategory.equals(getAllScriptsCategory().getUuid())) {
            targetCategory = CUSTOM_SCRIPTS_CATEGORY_UUID;
        }

        // Don't use the all identities category
        if (targetCategory.equals(getAllIdentitiesCategory().getUuid())) {
            targetCategory = LOCAL_IDENTITIES_CATEGORY_UUID;
        }

        // Custom category stuff
        if (provider != null) {
            targetCategory = provider.getTargetCategory(store, targetCategory);
        }
        return getStoreCategoryIfPresent(targetCategory).orElseThrow();
    }

    public DataStoreCategory getStoreCategory(DataStoreEntry entry) {
        return getStoreCategoryIfPresent(entry.getCategoryUuid()).orElseThrow();
    }

    public Optional<DataStoreCategory> getStoreCategoryIfPresent(UUID uuid) {
        if (uuid == null) {
            return Optional.empty();
        }

        return storeCategories.stream()
                .filter(n -> {
                    return Objects.equals(n.getUuid(), uuid);
                })
                .findFirst();
    }

    public Optional<DataStoreEntry> getStoreEntryIfPresent(@NonNull String name) {
        return storeEntriesSet.stream()
                .filter(n -> n.getName().equalsIgnoreCase(name))
                .findFirst();
    }

    public String getStoreEntryDisplayName(DataStoreEntry entry) {
        if (entry == null) {
            return "Unknown";
        }

        if (!entry.getValidity().isUsable()) {
            return entry.getName();
        }

        return entry.getProvider().displayName(entry);
    }

    public DataStoreCategoryConfig getEffectiveCategoryConfig(DataStoreEntry entry) {
        var category = getStoreCategoryIfPresent(entry.getCategoryUuid());
        if (category.isEmpty()) {
            return DataStoreCategoryConfig.empty();
        }

        return getEffectiveCategoryConfig(category.get());
    }

    public DataStoreCategoryConfig getEffectiveCategoryConfig(DataStoreCategory category) {
        var hierarchy = getCategoryParentHierarchy(category);
        return DataStoreCategoryConfig.merge(hierarchy.stream()
                .map(dataStoreCategory -> dataStoreCategory.getConfig())
                .toList());
    }

    public Optional<DataStoreEntry> getStoreEntryIfPresent(UUID id) {
        if (id == null) {
            return Optional.empty();
        }

        // Entries are equal by uuid, so a cached entry works as a lookup key even if it was replaced or removed
        var cached = storeEntryUuidCache.get(id);
        if (cached != null) {
            var current = storeEntries.get(cached);
            if (current != null) {
                return Optional.of(current);
            }
        }

        var found = storeEntriesSet.stream().filter(e -> e.getUuid().equals(id)).findAny();
        if (found.isPresent()) {
            storeEntryUuidCache.put(id, found.get());
        } else {
            storeEntryUuidCache.remove(id);
        }
        return found;
    }

    public Set<DataStoreEntry> getStoreEntries() {
        return storeEntriesSet;
    }

    public DataStoreEntry getOrCreateNewSyntheticEntry(DataStoreEntry parent, String name, DataStore store) {
        var forStore = getStoreEntryIfPresent(store, false);
        if (forStore.isPresent()) {
            return forStore.get();
        }

        return DataStoreEntry.createNew(UUID.randomUUID(), parent.getCategoryUuid(), name, store);
    }

    public DataStoreEntry getStoreEntry(UUID id) {
        return getStoreEntryIfPresent(id).orElseThrow();
    }

    public DataStoreEntry local() {
        return getStoreEntryIfPresent(LOCAL_ID)
                .orElseThrow(() ->
                        new IllegalStateException("Missing local machine connection, restart is required to fix this"));
    }
}
