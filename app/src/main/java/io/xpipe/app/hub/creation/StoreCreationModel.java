package io.xpipe.app.hub.creation;

import io.xpipe.app.comp.base.OptionsComp;
import io.xpipe.app.platform.GlobalBooleanProperty;
import io.xpipe.app.hub.action.impl.OpenHubMenuLeafProvider;
import io.xpipe.app.hub.entry.StoreChangeConfirmation;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.SimpleValidator;
import io.xpipe.app.platform.Validator;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageElement;
import io.xpipe.app.storage.DataStoreCategory;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreProvider;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.store.ValidatableStore;
import io.xpipe.app.util.*;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.FieldDefaults;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@Getter
public class StoreCreationModel {

    ObjectProperty<DataStore> initialStore = new SimpleObjectProperty<>();
    // The existing store as rebuilt by the dialog, which can differ from the stored one, e.g. by filled in defaults
    ObjectProperty<DataStore> initialExistingStore = new SimpleObjectProperty<>();
    Property<DataStoreProvider> provider;
    ObjectProperty<DataStore> store;
    Predicate<DataStoreProvider> filter;
    // Changed by the validation thread while the dialog adds and removes listeners
    BooleanProperty busy = new GlobalBooleanProperty();
    Property<Validator> validator = new SimpleObjectProperty<>(new SimpleValidator());
    BooleanProperty finished = new SimpleBooleanProperty();
    ObjectProperty<GuiDialog> activeDialog = new SimpleObjectProperty<>();
    BooleanProperty showing = new SimpleBooleanProperty();
    ObservableValue<DataStoreEntry> entry;
    BooleanProperty skippable = new SimpleBooleanProperty();
    BooleanProperty connectable = new SimpleBooleanProperty();
    Property<String> name;
    DataStoreEntry existingEntry;
    List<DataStore> existingDependencies;
    boolean staticDisplay;
    StoreCreationConsumer consumer;
    ObservableBooleanValue syncable;
    UUID newEntryUuid;
    UUID cacheTargetUuid;
    String defaultName;
    boolean confirmChanges;

    public StoreCreationModel(
            Property<DataStoreProvider> provider,
            ObjectProperty<DataStore> store,
            Predicate<DataStoreProvider> filter,
            String initialName,
            DataStoreEntry existingEntry,
            boolean staticDisplay,
            StoreCreationConsumer consumer,
            boolean confirmChanges) {
        this.provider = provider;
        this.store = store;
        this.filter = filter;
        this.existingEntry = existingEntry;
        this.confirmChanges = confirmChanges;
        this.name = new SimpleStringProperty(
                !isTemplate() ? initialName != null && !initialName.isEmpty() ? initialName : null : null);
        this.defaultName = isTemplate() && initialName != null && !initialName.isEmpty() ? initialName : null;
        this.existingDependencies = existingEntry != null
                ? DataStorage.get().getDependencies(existingEntry).stream()
                        .<DataStore>map(ref -> ref.getStore())
                        .toList()
                : null;
        this.staticDisplay = staticDisplay;
        this.consumer = consumer;
        this.newEntryUuid = UUID.randomUUID();
        this.cacheTargetUuid = existingEntry != null && !DataStorage.get().getEffectiveReadOnlyState(existingEntry)
                ? existingEntry.getUuid()
                : newEntryUuid;

        this.provider.addListener((c, o, n) -> {
            store.unbind();
            store.setValue(null);
            if (n != null) {
                store.setValue(n.defaultStore(
                        getTargetCategory(existingEntry != null ? existingEntry.getCategoryUuid() : null)));
            }
        });

        this.provider.subscribe((n) -> {
            if (n != null) {
                connectable.setValue(n.canConnectDuringCreation());
            }
        });

        this.validator.addListener((observable, oldValue, newValue) -> {
            Platform.runLater(() -> {
                newValue.validate();
            });
        });

        this.entry = Bindings.createObjectBinding(
                () -> {
                    var effectiveName = name.getValue() != null ? name.getValue() : defaultName;
                    if (effectiveName == null || store.getValue() == null) {
                        return null;
                    }

                    var initial = DataStoreEntry.createNew(
                            newEntryUuid, DataStorage.get().getSelectedCategory().getUuid(), effectiveName, store.getValue());
                    var entryRef = existingEntry != null
                            ? existingEntry
                            : DataStorage.get().getDefaultDisplayParent(initial).orElse(initial);
                    var targetCategory = getTargetCategory(entryRef.getCategoryUuid());
                    var e = DataStoreEntry.createNew(newEntryUuid, targetCategory.getUuid(), effectiveName, store.getValue());

                    if (!store.getValue().equals(e.getStore())) {
                        ErrorEventFactory.fromMessage("Store serialization mismatch")
                                .handle();
                    }

                    return e;
                },
                name,
                store);

        this.syncable = Bindings.createBooleanBinding(
                () -> {
                    var targetCategory = getTargetCategory(
                            existingEntry != null
                                    ? existingEntry.getCategoryUuid()
                                    : StoreViewState.get()
                                            .getActiveCategory()
                                            .getValue()
                                            .getCategory()
                                            .getUuid());
                    var entry = DataStoreEntry.createNew(
                            UUID.randomUUID(), targetCategory.getUuid(), "Temp", store.getValue());
                    return DataStorage.get().shouldSync(entry, false);
                },
                store,
                StoreViewState.get().getActiveCategory());

        skippable.bind(Bindings.createBooleanBinding(
                () -> {
                    if (entry.getValue() != null
                            && store.get().isComplete()
                            && store.get() instanceof ValidatableStore) {
                        if (existingEntry != null) {
                            return !existingEntry.isTemplate()
                                    || !existingEntry.getName().equals(name.getValue());
                        } else {
                            return true;
                        }
                    } else {
                        return false;
                    }
                },
                store,
                name));
    }

    void onStoreDialogBuilt(boolean showsExistingStore) {
        initialStore.setValue(store.getValue());
        if (showsExistingStore && existingEntry != null && initialExistingStore.getValue() == null) {
            initialExistingStore.setValue(store.getValue());
        }
    }

    private DataStoreCategory getTargetCategory(UUID baseCategory) {
        return DataStorage.get().getTargetCategory(provider.getValue(), store.getValue(), baseCategory);
    }

    ObservableBooleanValue canConnect() {
        return connectable
                .not()
                .or(Bindings.createBooleanBinding(
                        () -> {
                            return store.getValue() == null || !store.getValue().isComplete();
                        },
                        store));
    }

    ObservableBooleanValue canSave() {
        return Bindings.createBooleanBinding(
                () -> {
                    return name.getValue() != null
                            && store.get() != null
                            && store.get().isComplete();
                },
                name,
                store);
    }

    boolean isTemplate() {
        return existingEntry != null
                && (existingEntry.getUuid().equals(StoreQuickConnect.STORE_ID) || existingEntry.isTemplate());
    }

    void connect() {
        var temp = entry.getValue() != null ? entry.getValue() : DataStoreEntry.createTempWrapper(store.getValue());
        var action = OpenHubMenuLeafProvider.Action.builder().ref(temp.ref()).build();
        action.executeAsync();
    }

    boolean isQuickConnect() {
        return existingEntry != null && existingEntry.getUuid().equals(StoreQuickConnect.STORE_ID);
    }

    boolean hasBeenModified() {
        if (initialStore.getValue() == null) {
            return true;
        }

        var eq = initialStore.getValue().equals(store.getValue());
        return !eq;
    }

    boolean wasChanged() {
        if (existingEntry == null) {
            return true;
        }

        var baseline = initialExistingStore.getValue() != null
                ? initialExistingStore.getValue()
                : existingEntry.getStore();
        if (!baseline.equals(store.getValue())) {
            return true;
        }

        var newDependencies = DataStorage.get().getDependencies(entry.getValue()).stream()
                .map(ref -> ref.getStore())
                .toList();
        if (!existingDependencies.equals(newDependencies)) {
            return true;
        }

        return false;
    }

    boolean confirmChangesIfNeeded() {
        if (!confirmChanges
                || existingEntry == null
                || existingEntry.getValidity() != DataStoreEntry.Validity.COMPLETE
                || !DataStorage.get().getStoreEntries().contains(existingEntry)
                || DataStorage.get().getEffectiveReadOnlyState(existingEntry)) {
            return true;
        }

        var changed = wasChanged() || !Objects.equals(existingEntry.getName(), name.getValue());
        if (!changed) {
            return true;
        }

        return StoreChangeConfirmation.confirmEdit(existingEntry);
    }

    void finish() {
        if (finished.get()) {
            return;
        }

        if (store.getValue() == null) {
            return;
        }

        if (!validator.getValue().validate()) {
            OptionsComp.scrollToFirstFailedCheck(validator.getValue());
            var msg = validator
                    .getValue()
                    .getValidationResult()
                    .getMessages()
                    .getFirst()
                    .getText();
            ErrorEventFactory.fromMessage(msg).expected().handle();
            return;
        }

        if (!confirmChangesIfNeeded()) {
            return;
        }

        // We didn't change anything
        if (store.getValue().isComplete() && !wasChanged() && !isTemplate()) {
            commit(false);
            return;
        }

        var currentEntry = entry.getValue();
        if (currentEntry == null) {
            return;
        }

        ThreadHelper.runAsync(() -> {
            if (busy.get()) {
                return;
            }

            // The validation can modify the store, e.g. when accepting additional ssh options
            DataStorageElement.Listener storeListener = () -> {
                var updated = currentEntry.getStore();
                Platform.runLater(() -> {
                    if (updated != null && !finished.get() && !updated.equals(store.getValue())) {
                        store.setValue(updated);
                    }
                });
            };
            try (var ignored = new BooleanScope(busy).exclusive().start()) {
                DataStorage.get().addStoreEntryInProgress(currentEntry);
                currentEntry.addListener(storeListener);
                validate(currentEntry);

                // If the validation happens while the dialog is minimized, remove queue entry
                var queueEntry = StoreCreationQueueEntry.findExisting(existingEntry);
                if (queueEntry.isPresent()) {
                    queueEntry.get().hide();
                }

                // The dialog might be completely closed, then discard changes
                // Updating the store property recreates the entry binding, so commit the entry that was validated
                if (showing.get() || queueEntry.isPresent()) {
                    commit(currentEntry, true);
                }
            } catch (Throwable ex) {
                if (ex instanceof ValidationException) {
                    ErrorEventFactory.expected(ex);
                }

                var event = ErrorEventFactory.fromThrowable(ex);
                var queueEntry = StoreCreationQueueEntry.findExisting(existingEntry);
                if (queueEntry.isEmpty() && !showing.get()) {
                    event.omit();
                }
                event.handle();
            } finally {
                currentEntry.removeListener(storeListener);
                if (DataStorage.get() != null) {
                    DataStorage.get().removeStoreEntryInProgress(currentEntry);
                }
            }
        });
    }

    private void validate(DataStoreEntry currentEntry) throws Throwable {
        var s = currentEntry.getStore();
        if (s == null) {
            return;
        }

        // The validated entry has a different uuid than the existing entry that it is applied to
        DataStorage.get().checkNoDependencyCycle(s, currentEntry, existingEntry);
        s.checkComplete();

        if (s instanceof ShellStore ss) {
            // Start session for later
            ss.getOrStartSession();
        } else if (s instanceof ValidatableStore vs) {
            vs.validate();
        }
    }

    void showDocs() {
        Hyperlinks.open(provider.getValue().getHelpLink().getLink());
    }

    ObservableBooleanValue canShowDocs() {
        var disable = Bindings.createBooleanBinding(
                () -> {
                    return provider.getValue() == null || provider.getValue().getHelpLink() == null;
                },
                provider);
        return disable;
    }

    boolean commit(boolean validated) {
        var committedEntry = entry.getValue();
        // This can be called without any prior validation, e.g. when skipping it
        if (committedEntry != null) {
            try {
                DataStorage.get().checkNoDependencyCycle(committedEntry.getStore(), committedEntry, existingEntry);
            } catch (ValidationException ex) {
                ErrorEventFactory.fromThrowable(ex).expected().handle();
                return false;
            }
        }

        commit(committedEntry, validated);
        return true;
    }

    private void commit(DataStoreEntry committedEntry, boolean validated) {
        if (finished.get()) {
            return;
        }

        finished.setValue(true);
        var dialog = activeDialog.get();
        ThreadHelper.runAsync(() -> {
            var stored = consumer.consume(committedEntry, validated);
            if (stored != null && dialog != null && dialog.getOnFinish() != null) {
                dialog.getOnFinish().accept(stored);
            }
        });
    }

    public String storeTypeNameKey() {
        var p = provider.getValue();
        var nameKey = p == null
                        || p.getCreationCategory() == null
                        || p.getCreationCategory().getCategory().equals(DataStorage.ALL_CONNECTIONS_CATEGORY_UUID)
                ? "connection"
                : p.getCreationCategory().getCategory().equals(DataStorage.ALL_SCRIPTS_CATEGORY_UUID)
                        ? "script"
                        : "identity";
        return nameKey;
    }

    public String getTitleKey() {
        var typeKey = storeTypeNameKey();
        var actionKey = getExistingEntry() != null ? "Edit" : "Add";
        return typeKey + actionKey;
    }
}
