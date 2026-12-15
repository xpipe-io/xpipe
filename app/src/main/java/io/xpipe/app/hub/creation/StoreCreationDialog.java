package io.xpipe.app.hub.creation;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.secret.DataStorageAccessHandler;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.DataStoreProvider;
import io.xpipe.app.util.*;

import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.function.Consumer;
import java.util.function.Predicate;

public class StoreCreationDialog {

    public static StoreCreationModel showEdit(DataStoreEntry e) {
        return showEdit(e, dataStoreEntry -> {});
    }

    public static StoreCreationModel showEdit(DataStoreEntry e, Consumer<DataStoreEntry> c) {
        return showEdit(e, e.getStore(), true, true, c);
    }

    public static StoreCreationModel showEdit(DataStoreEntry e, boolean confirmChanges) {
        return showEdit(e, e.getStore(), true, true, dataStoreEntry -> {}, confirmChanges);
    }

    public static StoreCreationModel showEdit(
            DataStoreEntry e,
            DataStore base,
            boolean addToStorage,
            boolean switchCategory,
            Consumer<DataStoreEntry> c) {
        return showEdit(e, base, addToStorage, switchCategory, c, true);
    }

    public static StoreCreationModel showEdit(
            DataStoreEntry e,
            DataStore base,
            boolean addToStorage,
            boolean switchCategory,
            Consumer<DataStoreEntry> c,
            boolean confirmChanges) {
        StoreCreationConsumer consumer = (newE, validated) -> {
            if (!addToStorage) {
                DataStorage.get().carryOverEntryMetadata(e, newE);
                DataStorage.get().updateEntry(e, newE);
                c.accept(e);
                return e;
            }

            var inStorage = DataStorage.get().getStoreEntries().contains(e);
            if (inStorage && DataStorage.get().getEffectiveReadOnlyState(e)) {
                ErrorEventFactory.fromMessage("Unable to save changes as " + e.getName() + " is read-only")
                        .expected()
                        .handle();
                return null;
            }

            if (!inStorage) {
                DataStorage.get().addStoreEntryIfNotPresent(newE);
            } else {
                var wasChanged = !e.getStore().equals(newE.getStore());
                var madeValid = !e.getValidity().isUsable() && newE.getValidity().isUsable();

                // We might still have changed some auxiliary config value
                // So, always force an update, regardless of wasChanged
                DataStorage.get().carryOverEntryMetadata(e, newE);
                DataStorage.get().updateEntry(e, newE);

                if (wasChanged
                        && madeValid
                        && validated
                        && e.getProvider().shouldShowScan()
                        && AppPrefs.get()
                                .openConnectionSearchWindowOnConnectionCreation()
                                .get()) {
                    ScanDialog.showSingleAsync(e);
                }
            }

            if (switchCategory) {
                // Select new category if needed
                // The category might have been removed while the dialog was open
                var cat = DataStorage.get().getStoreCategoryIfPresent(e.getCategoryUuid());
                if (cat.isPresent()) {
                    PlatformThread.runLaterIfNeeded(() -> {
                        StoreViewState.get()
                                .selectCategoryIntoViewIfNeeded(
                                        StoreViewState.get().getCategoryWrapper(cat.get()));
                    });
                }
            }

            c.accept(e);
            return inStorage ? e : newE;
        };
        return show(e.getName(), DataStoreProvider.byStore(base), base, v -> true, consumer, true, e, confirmChanges);
    }

    public static StoreCreationModel showCreation(DataStoreProvider selected, DataStoreCreationCategory category) {
        return showCreation(
                null,
                selected != null ? selected.defaultStore(DataStorage.get().getSelectedCategory()) : null,
                category,
                ignored -> {},
                true);
    }

    public static StoreCreationModel showCreation(
            String name,
            DataStore base,
            DataStoreCreationCategory category,
            Consumer<DataStoreEntry> listener,
            boolean selectCategory) {
        var prov = base != null ? DataStoreProvider.byStore(base) : null;
        StoreCreationConsumer consumer = (e, validated) -> {
            DataStoreEntry returned = null;
            try {
                returned = DataStorage.get().addStoreEntryIfNotPresent(e);
                listener.accept(returned);
                if (validated
                        && e.getProvider().shouldShowScan()
                        && AppPrefs.get()
                                .openConnectionSearchWindowOnConnectionCreation()
                                .get()) {
                    ScanDialog.showSingleAsync(e);
                }

                if (selectCategory) {
                    // Select new category if needed
                    // The category might have been removed while the dialog was open
                    var cat = DataStorage.get().getStoreCategoryIfPresent(e.getCategoryUuid());
                    if (cat.isPresent()) {
                        PlatformThread.runLaterIfNeeded(() -> {
                            StoreViewState.get()
                                    .selectCategoryIntoViewIfNeeded(
                                            StoreViewState.get().getCategoryWrapper(cat.get()));
                        });
                    }
                }
            } catch (Exception ex) {
                ErrorEventFactory.fromThrowable(ex).handle();
            }
            return returned;
        };
        return show(
                name,
                prov,
                base,
                dataStoreProvider -> (category != null
                                && dataStoreProvider.allowCreation()
                                && category.equals(dataStoreProvider.getCreationCategory()))
                        || dataStoreProvider.equals(prov),
                consumer,
                false,
                null,
                true);
    }

    private static StoreCreationModel show(
            String initialName,
            DataStoreProvider provider,
            DataStore s,
            Predicate<DataStoreProvider> filter,
            StoreCreationConsumer con,
            boolean staticDisplay,
            DataStoreEntry existingEntry,
            boolean confirmChanges) {
        if (!DataStorageAccessHandler.getInstance().isAccessible()) {
            throw ErrorEventFactory.expected(new IllegalStateException("Current vault encryption is not accessible. Vault data can't be modified in this state"));
        }

        var ex = StoreCreationQueueEntry.findExisting(existingEntry);
        if (ex.isPresent()) {
            ex.get().execute();
            return null;
        }

        var prop = new SimpleObjectProperty<>(provider);
        var store = new SimpleObjectProperty<>(s);
        var model = new StoreCreationModel(
                prop, store, filter, initialName, existingEntry, staticDisplay, con, confirmChanges);
        var modal = createModalOverlay(model);
        modal.show();
        return model;
    }

    private static void showNotice() {
        var shown = AppCache.getBoolean("creationMinimizeDialogShown", false);
        if (!shown) {
            var modal = ModalOverlay.of(
                    "creationMinimizeNoticeTitle", AppDialog.dialogTextKey("creationMinimizeNoticeContent"));
            modal.addButton(ModalButton.ok());
            AppDialog.show(modal);
            AppCache.update("creationMinimizeDialogShown", true);
        }
    }

    private static ModalOverlay createModalOverlay(StoreCreationModel model) {
        var comp = new StoreCreationComp(model);
        comp.prefWidth(650);
        var nameKey = model.isTemplate() ? "quickConnect" : model.getTitleKey();
        var modal = ModalOverlay.of(nameKey, comp);
        comp.apply(struc -> {
            struc.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
                if (e.getCode() == KeyCode.ESCAPE) {
                    var changed = model.hasBeenModified();
                    if (!changed) {
                        modal.close();
                        e.consume();
                    }
                }
            });
        });

        var queueEntry = StoreCreationQueueEntry.of(model, modal);

        modal.setHideAction(() -> {
            AppLayoutModel.get().showQueueEntry(queueEntry);
            showNotice();
        });

        AppLayoutModel.get().getSelected().addListener(new ChangeListener<>() {
            @Override
            public void changed(
                    ObservableValue<? extends AppLayoutModel.Entry> observable,
                    AppLayoutModel.Entry oldValue,
                    AppLayoutModel.Entry newValue) {
                var gone = !modal.isShowing()
                        && !AppLayoutModel.get().getQueueEntries().contains(queueEntry);
                if (model.getFinished().get() || gone) {
                    observable.removeListener(this);
                    return;
                }

                if (!modal.isShowing()) {
                    return;
                }

                modal.hide();
                AppLayoutModel.get().showQueueEntry(queueEntry);
                showNotice();
            }
        });
        modal.setRequireCloseButtonForClose(true);

        var loadingLabel = new LabelComp(Bindings.createStringBinding(
                () -> {
                    return model.getBusy().get() ? AppI18n.get("testingConnection") : null;
                },
                model.getBusy(),
                AppI18n.activeLanguage()));
        modal.addButtonBarComp(loadingLabel);
        modal.addButtonBarComp(RegionBuilder.hspacer());
        modal.addButton(new ModalButton(
                        "docs",
                        () -> {
                            model.showDocs();
                        },
                        false,
                        false)
                .augment(button -> {
                    button.visibleProperty().bind(Bindings.not(model.canShowDocs()));
                }));
        if (model.isTemplate() && !model.isQuickConnect()) {
            modal.addButton(new ModalButton(
                            "saveAs",
                            () -> {
                                if (model.commit(false)) {
                                    modal.close();
                                }
                            },
                            false,
                            false)
                    .augment(button -> {
                        button.disableProperty().bind(Bindings.not(model.canSave()));
                    }));
        }
        if (!model.isTemplate()) {
            modal.addButton(new ModalButton(
                            "connect",
                            () -> {
                                model.connect();
                            },
                            false,
                            false)
                    .augment(button -> {
                        button.visibleProperty().bind(Bindings.not(model.canConnect()));
                    }));
            modal.addButton(new ModalButton(
                            "skip",
                            () -> {
                                if (!model.confirmChangesIfNeeded()) {
                                    return;
                                }

                                if (model.commit(false)) {
                                    modal.close();
                                }
                            },
                            false,
                            false))
                    .augment(button -> {
                        button.visibleProperty().bind(model.getSkippable());
                        button.disableProperty().bind(PlatformThread.sync(model.getBusy()));
                    });
        }

        modal.addButton(new ModalButton(
                        model.isTemplate() ? "connect" : "finish",
                        () -> {
                            model.finish();
                        },
                        false,
                        true))
                .augment(button -> {
                    button.graphicProperty()
                            .bind(Bindings.createObjectBinding(
                                    () -> {
                                        return model.getBusy().get()
                                                ? new LoadingIconComp(model.getBusy(), AppFontSizes::base)
                                                        .style("busy-loading-icon")
                                                        .build()
                                                : null;
                                    },
                                    PlatformThread.sync(model.getBusy())));
                    button.textProperty()
                            .bind(Bindings.createStringBinding(
                                    () -> {
                                        return !model.getBusy().get()
                                                ? AppI18n.get(model.isTemplate() ? "connect" : "finish")
                                                : null;
                                    },
                                    PlatformThread.sync(model.getBusy()),
                                    AppI18n.activeLanguage()));
                });
        model.getFinished().addListener((obs, oldValue, newValue) -> {
            modal.close();
        });
        return modal;
    }
}
