package io.xpipe.app.hub.list;

import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.AppSizeBreakpoints;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.hub.category.StoreCategoryDrag;
import io.xpipe.app.hub.category.StoreCategoryDragComp;
import io.xpipe.app.hub.category.StoreCategoryWrapper;
import io.xpipe.app.hub.entry.StoreEntryActionProviderSelectionState;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.section.StoreSection;
import io.xpipe.app.hub.section.StoreSectionSelector;
import io.xpipe.app.hub.section.StoreSectionSortMode;
import io.xpipe.app.hub.section.StoreSectionState;
import io.xpipe.app.identity.IdentityMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageListener;
import io.xpipe.app.storage.DataStoreCategory;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStoreUsageCategory;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.ObservableSubscriber;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableIntegerValue;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.scene.input.DataFormat;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Region;

import lombok.Getter;

import java.time.Duration;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class StoreViewState {

    private static StoreViewState INSTANCE;

    private static final DataFormat SECTION_DRAG_DATA_FORMAT = new DataFormat("application/xpipe-section-drag");

    @Getter
    private final DerivedObservableList<StoreEntryWrapper> allEntries =
            DerivedObservableList.synchronizedArrayList(true);

    @Getter
    private final DerivedObservableList<StoreCategoryWrapper> categories =
            DerivedObservableList.synchronizedArrayList(true);

    @Getter
    private final ObservableSubscriber entriesListVisibilityTrigger = new ObservableSubscriber();

    @Getter
    private final ObservableSubscriber entriesListRefreshTrigger = new ObservableSubscriber();

    private final ObservableSubscriber categoriesListVisibilityTrigger = new ObservableSubscriber();

    @Getter
    private final Property<StoreCategoryWrapper> activeCategory = new SimpleObjectProperty<>();

    @Getter
    private final Property<StoreSectionSortMode> sortMode = new SimpleObjectProperty<>();

    @Getter
    private final BooleanProperty batchMode = new SimpleBooleanProperty(false);

    @Getter
    private final BooleanProperty agentMode = new SimpleBooleanProperty(false);

    @Getter
    private final ObjectProperty<IdentityMode> identityMode = new SimpleObjectProperty<>(IdentityMode.DEFAULT);

    @Getter
    private final DerivedObservableList<StoreEntryWrapper> batchModeSelection =
            DerivedObservableList.synchronizedArrayList(true);

    private final Set<StoreEntryWrapper> batchModeSelectionSet = new HashSet<>();

    @Getter
    private final Property<StoreSectionDrag> sectionDragOperation = new SimpleObjectProperty<>();

    @Getter
    private final ObjectProperty<StoreCategoryDrag> categoryDragOperation = new SimpleObjectProperty<>();

    @Getter
    private final DerivedObservableList<StoreEntryWrapper> effectiveBatchModeSelection =
            batchModeSelection.filtered(storeEntryWrapper -> {
                if (storeEntryWrapper.getEntry().getProvider().getUsageCategory() == DataStoreUsageCategory.GROUP) {
                    return false;
                }

                return true;
            });

    private final Map<DataStoreEntry, StoreEntryWrapper> entryWrapperMap = new HashMap<>();

    private final Map<DataStoreCategory, StoreCategoryWrapper> categoryWrapperMap = new HashMap<>();

    @Getter
    private boolean initialized = false;

    @Getter
    private StoreSection currentTopLevelSection;

    private StoreViewState() {
        initBusyListener();
        initContent();
        addListeners();
    }

    public static void init() {
        if (INSTANCE != null) {
            return;
        }

        INSTANCE = new StoreViewState();
        INSTANCE.initSortMode();
        INSTANCE.initModes();
        INSTANCE.updateWrappers();
        INSTANCE.initSections();
        INSTANCE.updateWrappers();
        INSTANCE.initFilterListener();
        INSTANCE.initBatchListeners();
        INSTANCE.initialized = true;
    }

    public static void reset() {
        if (INSTANCE == null) {
            return;
        }

        var active = INSTANCE.activeCategory.getValue().getCategory();
        if (active != null) {
            AppCache.update("selectedCategory", active.getUuid());
        }

        var globalMode = INSTANCE.sortMode.getValue();
        if (globalMode != null) {
            AppCache.update("sortMode", globalMode.getId());
        }

        AppCache.update("agentMode", INSTANCE.agentMode.get());
        AppCache.update("identityMode", INSTANCE.identityMode.getValue().getId());

        StoreSectionSortMode.resetCaches();
        INSTANCE = null;
    }

    public static StoreViewState get() {
        return INSTANCE;
    }

    public List<String> getAllAvailableTags() {
        var l = new LinkedHashSet<String>();
        for (StoreEntryWrapper storeEntryWrapper : getAllEntries().getList()) {
            l.addAll(storeEntryWrapper.getTags());
        }
        return l.stream().sorted().toList();
    }

    public Comparator<StoreSection> createEffectiveSortMode(
            Comparator<StoreSection> customComparator, int updateIndex) {
        var global = sortMode.getValue();
        var globalIndex = global != null
                && (global.equals(StoreSectionSortMode.INDEX_DESC) || global.equals(StoreSectionSortMode.INDEX_ASC));
        var tie = customComparator != null
                ? customComparator
                : !globalIndex
                        ? StoreSectionSortMode.INDEX_DESC.comparator(updateIndex)
                        : StoreSectionSortMode.DATE_DESC.comparator(updateIndex);
        var fallback = Comparator.<StoreSection, String>comparing(
                sec -> sec.getWrapper().getName().getValue());
        var failed = Comparator.<StoreSection>comparingInt(value -> {
            if (value.getWrapper().getValidity().getValue() == DataStoreEntry.Validity.LOAD_FAILED) {
                return 1;
            }

            return 0;
        });
        return global != null
                ? failed.thenComparing(global.comparator(updateIndex).thenComparing(tie))
                        .thenComparing(fallback)
                : failed.thenComparing(tie).thenComparing(fallback);
    }

    public Dragboard startSectionDrag(StoreSection section, Region r) {
        var dragTarget = new StoreSectionDrag.UndeterminedTarget();
        var selection = new ArrayList<>(batchModeSelection.getList());
        if (!selection.contains(section.getWrapper())) {
            selection.add(section.getWrapper());
        }
        var drag = new StoreSectionDrag(selection, dragTarget);
        this.sectionDragOperation.setValue(drag);

        Dragboard db = r.startDragAndDrop(TransferMode.ANY);
        db.setContent(Map.of(SECTION_DRAG_DATA_FORMAT, "dummy"));

        var image = StoreSectionDragComp.snapshot(selection);
        db.setDragView(image, -20, -2);

        return db;
    }

    public Dragboard startCategoryDrag(StoreCategoryWrapper category, Region r) {
        var dragTarget = new StoreCategoryDrag.UndeterminedTarget();
        var selection = new ArrayList<StoreCategoryWrapper>();
        selection.add(category);

        var drag = new StoreCategoryDrag(category, dragTarget);
        this.categoryDragOperation.setValue(drag);

        updateAllCategories();

        Dragboard db = r.startDragAndDrop(TransferMode.ANY);
        db.setContent(Map.of(SECTION_DRAG_DATA_FORMAT, "dummy"));

        var image = StoreCategoryDragComp.snapshot(selection);
        db.setDragView(image, -20, -2);

        return db;
    }

    public void setSectionDragTarget(StoreSectionDrag.Target target) {
        var newOp = new StoreSectionDrag(sectionDragOperation.getValue().getSelection(), target);
        this.sectionDragOperation.setValue(newOp);
    }

    public void setCategoryDragTarget(StoreCategoryDrag.Target target) {
        var newOp = new StoreCategoryDrag(categoryDragOperation.getValue().getSelection(), target);
        this.categoryDragOperation.setValue(newOp);
    }

    public void stopSectionDrag() {
        this.sectionDragOperation.setValue(null);
    }

    public void stopCategoryDrag() {
        this.categoryDragOperation.setValue(null);

        updateAllCategories();
    }

    public ObservableIntegerValue entriesCount(Predicate<StoreEntryWrapper> filter, ObservableValue<?>... observables) {
        return Bindings.size(allEntries
                .filtered(
                        storeEntryWrapper -> {
                            if (!storeEntryWrapper.includeInConnectionCount()) {
                                return false;
                            }

                            return filter.test(storeEntryWrapper);
                        },
                        observables)
                .getList());
    }

    public boolean isBatchModeSelected(StoreEntryWrapper entry) {
        return batchModeSelectionSet.contains(entry);
    }

    public void refreshActiveCategory() {
        if (!initialized) {
            return;
        }

        if (getActiveCategory().getValue().isHierarchyExpanded()) {
            return;
        }

        StoreCategoryWrapper current = getActiveCategory().getValue();
        while ((current = current.getParent()) != null) {
            if (current.getParent() == null || current.getParent().getExpanded().get()) {
                activeCategory.setValue(current);
                break;
            }
        }
    }

    public void selectBatchMode(StoreSection section) {
        var wrapper = section.getWrapper();
        if (wrapper != null && wrapper.getEntry().getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
            return;
        }
        if (wrapper != null && !batchModeSelectionSet.contains(wrapper)) {
            batchModeSelection.getList().add(wrapper);
        }
        if (wrapper == null || wrapper.getEntry().getProvider().getUsageCategory() == DataStoreUsageCategory.GROUP) {
            var c = section.getShownChildren().getList();
            for (StoreSection storeSection : c) {
                selectBatchMode(storeSection);
            }
        }
    }

    public void unselectBatchMode(StoreSection section, boolean recursive) {
        var wrapper = section.getWrapper();
        if (wrapper != null && wrapper.getEntry().getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
            return;
        }
        if (wrapper != null) {
            batchModeSelection.getList().remove(wrapper);
        }
        if (wrapper == null || wrapper.getEntry().getProvider().getUsageCategory() == DataStoreUsageCategory.GROUP || recursive) {
            section.getAllChildren().getList().forEach(c -> unselectBatchMode(c, recursive));
        }
    }

    private void initSortMode() {
        String global = AppCache.getNonNull("sortMode", String.class, () -> null);
        var globalMode = global != null ? StoreSectionSortMode.fromId(global).orElse(null) : null;
        sortMode.setValue(globalMode != null ? globalMode : StoreSectionSortMode.INDEX_DESC);
    }

    private void initModes() {
        // The agent might have been removed in the meantime
        var agentAvailable = AppPrefs.get() != null && AppPrefs.get().agent().getValue() != null;
        agentMode.set(agentAvailable && AppCache.getBoolean("agentMode", false));
        if (agentMode.get() && activeCategory.getValue().getRoot().equals(getAllScriptsCategory())) {
            activeCategory.setValue(getAllConnectionsCategory());
        }

        String identity = AppCache.getNonNull("identityMode", String.class, () -> null);
        if (identity != null) {
            identityMode.setValue(IdentityMode.getById(identity).orElse(IdentityMode.DEFAULT));
        }
    }

    // Category counts include the counts of the child categories, so children have to be updated first
    public void updateAllCategories() {
        var depths = new HashMap<StoreCategoryWrapper, Integer>();
        for (var c : categories.getList()) {
            depths.put(c, DataStorage.get().getCategoryParentHierarchy(c.getCategory()).size());
        }
        categories.getList().stream()
                .sorted(Comparator.<StoreCategoryWrapper>comparingInt(c -> depths.get(c)).reversed())
                .forEach(c -> c.updateSingle());
    }

    public void updateWrappers() {
        updateAllCategories();
        allEntries.getList().forEach(e -> e.update());
    }

    private void initSections() {
        var selector = new StoreSectionSelector() {

            @Override
            public boolean excludeNonShown() {
                return true;
            }

            @Override
            public boolean matches(StoreEntryWrapper wrapper) {
                return true;
            }
        };
        try {
            var sectionState = new StoreSectionState(
                    allEntries.getList(),
                    entriesListRefreshTrigger,
                    entriesListVisibilityTrigger,
                    StoreFilterState.get().getEffectiveFilter(),
                    selector,
                    activeCategory,
                    batchModeSelection.getList(),
                    sortMode,
                    sectionDragOperation,
                    new ReadOnlyBooleanWrapper(true));
            currentTopLevelSection = sectionState.getRootSection();
        } catch (Exception exception) {
            var sectionState = new StoreSectionState(
                    FXCollections.observableArrayList(),
                    new ObservableSubscriber(),
                    new ObservableSubscriber(),
                    new ReadOnlyObjectWrapper<>(),
                    selector,
                    activeCategory,
                    FXCollections.emptyObservableList(),
                    new ReadOnlyObjectWrapper<>(),
                    new ReadOnlyObjectWrapper<>(),
                    new ReadOnlyBooleanWrapper(true));
            currentTopLevelSection = sectionState.getRootSection();
            ErrorEventFactory.fromThrowable(exception).handle();
        }
    }

    private void initFilterListener() {
        StoreFilterState.get().getEffectiveFilter().addListener((observable, oldValue, newValue) -> {
            onFilterUpdate(newValue);
        });
    }

    private void onFilterUpdate(StoreFilter newValue) {
        var all = getActiveCategory().getValue().getRoot();
        updateAllCategories();
        var matchingCats = categories.getList().stream()
                .filter(storeCategoryWrapper -> storeCategoryWrapper.getRoot().equals(all))
                .filter(storeCategoryWrapper -> storeCategoryWrapper.getDirectContainedEntries().getList().stream()
                        .anyMatch(wrapper -> wrapper.matchesFilter(newValue)))
                .toList();
        if (matchingCats.size() == 1) {
            var onlyMatch = matchingCats.getFirst();
            selectCategoryIntoViewIfNeeded(onlyMatch);
        }
    }

    public void selectCategoryIntoViewIfNeeded(StoreCategoryWrapper category) {
        StoreCategoryWrapper matchingParent = category;
        while ((matchingParent = matchingParent.getParent()) != null) {
            if (matchingParent.equals(activeCategory.getValue())) {
                break;
            }
        }

        if (matchingParent == null) {
            PlatformThread.runLaterIfNeeded(() -> {
                activeCategory.setValue(category);
            });
        }
    }

    private void initBatchListeners() {
        batchModeSelection.getList().addListener((ListChangeListener<? super StoreEntryWrapper>) c -> {
            if (c.getList().isEmpty()) {
                batchModeSelectionSet.clear();
                return;
            }

            while (c.next()) {
                if (c.wasAdded()) {
                    batchModeSelectionSet.addAll(c.getAddedSubList());
                } else if (c.wasRemoved()) {
                    c.getRemoved().forEach(batchModeSelectionSet::remove);
                }
            }
        });

        allEntries.getList().addListener((ListChangeListener<? super StoreEntryWrapper>) c -> {
            batchModeSelection.getList().retainAll(c.getList());
        });

        batchMode.addListener((observable, oldValue, newValue) -> {
            batchModeSelection.getList().clear();
        });

        agentMode.addListener((observable, oldValue, newValue) -> {
            // The scripts categories are hidden in agent mode
            var active = activeCategory.getValue();
            if (newValue && active != null && active.getRoot().equals(getAllScriptsCategory())) {
                activeCategory.setValue(getAllConnectionsCategory());
            }

            // Some actions are not available in agent mode
            StoreEntryActionProviderSelectionState.externalChange();
            allEntries.getList().forEach(StoreEntryWrapper::updateActionProviders);

            // Keep a mode that the user explicitly chose
            if (newValue
                    && identityMode.getValue().equals(IdentityMode.DEFAULT)
                    && IdentityMode.getAll().contains(IdentityMode.AGENT)) {
                identityMode.setValue(IdentityMode.AGENT);
            } else if (!newValue && identityMode.getValue().equals(IdentityMode.AGENT)) {
                identityMode.setValue(IdentityMode.DEFAULT);
            }
        });

        // The shown information can depend on the identity mode, e.g. the active identity of a mode identity
        identityMode.addListener((observable, oldValue, newValue) -> {
            if (!oldValue.getId().equals(newValue.getId())) {
                updateWrappers();
            }
        });

        sortMode.addListener((observable, oldValue, newValue) -> {
            batchModeSelection.getList().clear();
        });
    }

    private void initBusyListener() {
        // Don't use the effective busy state as that stays active for sessions that are enabled but can't start
        var connectionsBusy = AppLayoutModel.get().getConnectionsBusy();
        allEntries.getList().addListener((ListChangeListener<? super StoreEntryWrapper>) c -> {
            while (c.next()) {
                c.getRemoved().forEach(wrapper -> connectionsBusy.remove(wrapper.getBusy()));
                c.getAddedSubList().forEach(wrapper -> connectionsBusy.add(wrapper.getBusy()));
            }
        });
    }

    private void initContent() {
        for (DataStoreEntry e : DataStorage.get().getStoreEntries()) {
            var w = new StoreEntryWrapper(e);
            allEntries.getList().add(w);
            entryWrapperMap.put(e, w);
        }

        for (DataStoreCategory c : DataStorage.get().getStoreCategories()) {
            var w = new StoreCategoryWrapper(c);
            categories.getList().add(w);
            categoryWrapperMap.put(c, w);
        }

        var selected = AppCache.getNonNull("selectedCategory", UUID.class, () -> DataStorage.DEFAULT_CATEGORY_UUID);
        activeCategory.setValue(getCategoryWrapper(selected)
                .or(() -> getCategoryWrapper(DataStorage.DEFAULT_CATEGORY_UUID))
                .orElseThrow());
        DataStorage.get().setSelectedCategory(activeCategory.getValue().getCategory());

        activeCategory.addListener((observable, oldValue, newValue) -> {
            DataStorage.get().setSelectedCategory(newValue.getCategory());
            batchModeSelection.getList().clear();
            batchModeSelectionSet.clear();
        });
    }

    public boolean contains(StoreEntryWrapper wrapper) {
        return entryWrapperMap.containsKey(wrapper.getEntry());
    }

    public void triggerStoreListVisibilityUpdate() {
        if (AppOperationMode.isInStartup() || AppOperationMode.isInShutdown()) {
            return;
        }

        PlatformThread.runLaterIfNeeded(() -> {
            entriesListVisibilityTrigger.trigger();
        });
    }

    public void triggerStoreListUpdate() {
        if (AppOperationMode.isInStartup() || AppOperationMode.isInShutdown()) {
            return;
        }

        PlatformThread.runLaterIfNeeded(() -> {
            entriesListRefreshTrigger.trigger();
        });
    }

    public void createNewCategory(StoreCategoryWrapper parent) {
        var cat = DataStoreCategory.createNew(parent.getCategory().getUuid(), AppI18n.get("newCategory"));
        DataStorage.get().addStoreCategory(cat);
        // Ugly solution to ensure that the category is added to the scene
        GlobalTimer.delay(
                () -> {
                    Platform.runLater(() -> {
                        StoreCategoryWrapper wrapper;
                        synchronized (this) {
                            wrapper = categoryWrapperMap.get(cat);
                        }
                        if (wrapper != null) {
                            wrapper.getRenameTrigger().trigger();
                        }
                    });
                },
                Duration.ofMillis(500));
    }

    private void refreshIdentityMode() {
        PlatformThread.runLaterIfNeeded(() -> {
            var active = identityMode.getValue();
            identityMode.setValue(IdentityMode.getById(active.getId()).orElse(IdentityMode.DEFAULT));
        });
    }

    private void addListeners() {
        if (AppPrefs.get() != null) {
            Listeners.listenWeak(this, AppPrefs.get().condenseConnectionDisplay(), (s, v) -> {
                Platform.runLater(() -> {
                    synchronized (s) {
                        var l = new ArrayList<>(s.allEntries.getList());
                        s.allEntries.getList().clear();
                        s.allEntries.getList().setAll(l);
                    }
                });
            });

            Listeners.listenWeak(this, AppPrefs.get().showChildCategoriesInParentCategory(), (s, v) -> {
                s.triggerStoreListVisibilityUpdate();
            });

            // Pick up renames of the active mode and fall back if it is not available anymore
            Listeners.listenWeak(this, AppPrefs.get().identityModes(), (s, v) -> s.refreshIdentityMode());
            Listeners.listenWeak(this, AppPrefs.get().agent(), (s, v) -> s.refreshIdentityMode());

            // Action availability can depend on settings, e.g. the RDP client
            Listeners.listenWeak(this, AppPrefs.get().exitCounter(), (s, v) -> {
                StoreEntryActionProviderSelectionState.externalChange();
                s.allEntries.getList().forEach(StoreEntryWrapper::updateActionProviders);
            });
        }

        Listeners.listenWeak(this, AppI18n.activeLanguage(), (s, v) -> {
            s.updateWrappers();
        });

        // Only the shown action providers depend on the compact mode
        Listeners.listenWeak(this, AppSizeBreakpoints.compactMode(), (s, v) -> {
            s.allEntries.getList().forEach(StoreEntryWrapper::updateActionProviders);
        });

        getActiveCategory().addListener((observable, oldValue, newValue) -> {
            refreshActiveCategory();
        });

        // Watch out for synchronizing all calls to the entries and categories list!
        DataStorage.get().addListener(new DataStorageListener() {

            @Override
            public void onStoreListUpdate() {
                Platform.runLater(() -> {
                    triggerStoreListUpdate();
                });
            }

            @Override
            public void onStoreAdd(DataStoreEntry... entry) {
                Platform.runLater(() -> {
                    // Don't update anything if we have already reset
                    if (INSTANCE == null) {
                        return;
                    }

                    // Some entries might already be removed again
                    var wrappers = Arrays.stream(entry)
                            .map(StoreEntryWrapper::new)
                            .filter(storeEntryWrapper ->
                                    DataStorage.get().getStoreEntries().contains(storeEntryWrapper.getEntry()))
                            .collect(Collectors.toMap(w -> w.getEntry(), w -> w, (a, b) -> a));
                    wrappers.forEach((key, value) -> value.update());

                    synchronized (StoreViewState.this) {
                        entryWrapperMap.putAll(wrappers);
                        allEntries.getList().addAll(wrappers.values());
                    }

                    synchronized (StoreViewState.this) {
                        allEntries.getList().stream()
                                .map(storeEntryWrapper -> storeEntryWrapper.getEntry().getCategoryUuid())
                                .collect(Collectors.toSet())
                                .forEach(uuid -> getCategoryWrapper(uuid).ifPresent(StoreCategoryWrapper::updateHierarchy));
                    }

                    wrappers.forEach((key, value) -> value.update());
                });
            }

            @Override
            public void onStoreRemove(DataStoreEntry... entry) {
                List<StoreEntryWrapper> l;
                synchronized (StoreViewState.this) {
                    l = Arrays.stream(entry)
                            .map(entryWrapperMap::get)
                            .filter(Objects::nonNull)
                            .distinct()
                            .toList();
                }

                if (l.isEmpty()) {
                    return;
                }

                Platform.runLater(() -> {
                    // Don't update anything if we have already reset
                    if (INSTANCE == null) {
                        return;
                    }

                    synchronized (StoreViewState.this) {
                        allEntries.getList().removeAll(l);
                        for (StoreEntryWrapper w : l) {
                            entryWrapperMap.remove(w.getEntry());
                        }
                    }

                    updateAllCategories();
                    // Removed entries are not updated anymore, which would otherwise notify the parent
                    l.forEach(StoreEntryWrapper::updateParentActionProviders);
                });
            }

            @Override
            public void onCategoryAdd(DataStoreCategory category) {
                var l = new StoreCategoryWrapper(category);
                Platform.runLater(() -> {
                    // Don't update anything if we have already reset
                    if (INSTANCE == null) {
                        return;
                    }

                    l.updateHierarchy();

                    synchronized (StoreViewState.this) {
                        categoryWrapperMap.put(category, l);
                        categories.getList().add(l);
                    }

                    l.updateHierarchy();
                });
            }

            @Override
            public void onCategoryRemove(DataStoreCategory category) {
                Platform.runLater(() -> {
                    // Don't update anything if we have already reset
                    if (INSTANCE == null) {
                        return;
                    }

                    Optional<StoreCategoryWrapper> found;
                    synchronized (StoreViewState.this) {
                        found = Optional.ofNullable(categoryWrapperMap.get(category));
                    }
                    if (found.isEmpty()) {
                        return;
                    }

                    if (found.get().equals(activeCategory.getValue())) {
                        activeCategory.setValue(found.get().getParent());
                    }

                    synchronized (StoreViewState.this) {
                        categories.getList().remove(found.get());
                        categoryWrapperMap.remove(found.get().getCategory());
                    }

                    var p = found.get().getParent();
                    if (p != null) {
                        p.updateHierarchy();
                    }
                });
            }

            @Override
            public void onCategoryListUpdate() {
                Platform.runLater(() -> {
                    synchronized (StoreViewState.this) {
                        updateAllCategories();
                    }
                });
            }
        });
    }

    public Optional<StoreSection> getSectionForWrapper(StoreEntryWrapper wrapper) {
        return findSection(wrapper, false);
    }

    public Optional<StoreSection> getParentSectionForWrapper(StoreEntryWrapper wrapper) {
        return findSection(wrapper, true);
    }

    private Optional<StoreSection> findSection(StoreEntryWrapper wrapper, boolean returnParent) {
        if (currentTopLevelSection == null) {
            return Optional.empty();
        }

        // Starts with the root and ends with the entry itself
        var h = DataStorage.get().getStoreParentHierarchy(wrapper.getEntry());
        return findSection(getCurrentTopLevelSection(), h, returnParent);
    }

    private Optional<StoreSection> findSection(
            StoreSection parent, List<DataStoreEntry> hierarchy, boolean returnParent) {
        // An entry in a different category than its parent has a root section and one in its parent section.
        // Only the lists of shown sections are kept up to date, so prefer these
        return parent.getAllChildren().getList().stream()
                .filter(s -> hierarchy.contains(s.getEntry()))
                .sorted(Comparator.comparing((StoreSection s) ->
                                !parent.getShownChildren().getList().contains(s))
                        .thenComparing(s -> -hierarchy.indexOf(s.getEntry())))
                .flatMap(s -> s.getEntry().equals(hierarchy.getLast())
                        ? Stream.of(returnParent ? parent : s)
                        : findSection(s, hierarchy, returnParent).stream())
                .findFirst();
    }

    public void triggerCategoriesListVisibilityUpdate() {
        // Wrappers can be updated from other threads, e.g. during startup, but the lists are shown in the UI
        PlatformThread.runLaterIfNeeded(() -> {
            categoriesListVisibilityTrigger.trigger();
        });
    }

    public DerivedObservableList<StoreCategoryWrapper> getSortedCategories(
            StoreCategoryWrapper root, boolean requireExpanded) {
        Comparator<StoreCategoryWrapper> comparator = new Comparator<>() {
            @Override
            public int compare(StoreCategoryWrapper o1, StoreCategoryWrapper o2) {
                var o1Root = o1.getRoot();
                var o2Root = o2.getRoot();
                if (o1Root.equals(getAllConnectionsCategory()) && !o1Root.equals(o2Root)) {
                    return -1;
                }
                if (o2Root.equals(getAllConnectionsCategory()) && !o1Root.equals(o2Root)) {
                    return 1;
                }

                var p1 = o1.getParent();
                var p2 = o2.getParent();
                if (p1 == null && p2 == null) {
                    return 0;
                }

                if (p1 == null) {
                    return -1;
                }

                if (p2 == null) {
                    return 1;
                }

                if (o1.getDepth().getValue() > o2.getDepth().getValue()) {
                    if (p1 == o2) {
                        return 1;
                    }

                    return compare(p1, o2);
                }

                if (o1.getDepth().getValue() < o2.getDepth().getValue()) {
                    if (p2 == o1) {
                        return -1;
                    }

                    return compare(o1, p2);
                }

                var parent = compare(p1, p2);
                if (parent != 0) {
                    return parent;
                }

                return o1.nameProperty()
                        .getValue()
                        .compareToIgnoreCase(o2.nameProperty().getValue());
            }
        };
        var inRoot = categories.filtered(cat -> root == null || cat.getRoot().equals(root));
        // The expanded state can change at any time, so the list has to be refiltered when that happens
        var shown = requireExpanded
                ? inRoot.filtered(StoreCategoryWrapper::isHierarchyExpanded, categoriesListVisibilityTrigger)
                : inRoot;
        return shown.sorted(comparator);
    }

    public StoreCategoryWrapper getAllConnectionsCategory() {
        return getCategoryWrapper(DataStorage.ALL_CONNECTIONS_CATEGORY_UUID).orElseThrow();
    }

    public StoreCategoryWrapper getAllScriptsCategory() {
        return getCategoryWrapper(DataStorage.ALL_SCRIPTS_CATEGORY_UUID).orElseThrow();
    }

    public StoreCategoryWrapper getScriptSourcesCategory() {
        return getCategoryWrapper(DataStorage.SCRIPT_SOURCES_CATEGORY_UUID).orElseThrow();
    }

    public StoreCategoryWrapper getAllIdentitiesCategory() {
        return getCategoryWrapper(DataStorage.ALL_IDENTITIES_CATEGORY_UUID).orElseThrow();
    }

    public StoreEntryWrapper getEntryWrapper(DataStoreEntry entry) {
        StoreEntryWrapper r;
        synchronized (this) {
            r = entryWrapperMap.get(entry);
        }
        if (r == null) {
            throw new IllegalStateException("Entry wrapper for " + entry.getName() + " not found");
        }
        return r;
    }

    public Optional<StoreEntryWrapper> getEntryWrapperIfPresent(DataStoreEntry entry) {
        synchronized (this) {
            return Optional.ofNullable(entryWrapperMap.get(entry));
        }
    }

    public Optional<StoreCategoryWrapper> getCategoryWrapper(UUID uuid) {
        return DataStorage.get().getStoreCategoryIfPresent(uuid).map(c -> {
            synchronized (this) {
                return categoryWrapperMap.get(c);
            }
        });
    }

    public StoreCategoryWrapper getCategoryWrapper(DataStoreCategory entry) {
        StoreCategoryWrapper r;
        synchronized (this) {
            r = categoryWrapperMap.get(entry);
        }
        if (r == null) {
            throw new IllegalStateException("Category wrapper for " + entry.getName() + " not found");
        }
        return r;
    }
}
