package io.xpipe.ext.base.identity;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreChoicePopover;
import io.xpipe.app.hub.creation.StoreCreationDialog;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.identity.NoIdentityStrategy;
import io.xpipe.app.identity.SshIdentityStrategy;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.secret.OptionalEncryptedValue;
import io.xpipe.app.secret.SecretNoneStrategy;
import io.xpipe.app.secret.SecretRetrievalStrategy;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageSyncHandler;
import io.xpipe.app.storage.DataStoreAccessScope;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStoreCreationCategory;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.scene.control.ListCell;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.AnchorPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;

import atlantafx.base.theme.Styles;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class IdentitySelectComp extends RegionBuilder<HBox> {

    private final ObjectProperty<DataStoreEntryRef<IdentityStore>> selectedReference;
    private final Property<String> inPlaceUser;
    private final Property<SecretRetrievalStrategy> password;
    private final Property<SshIdentityStrategy> identityStrategy;
    private final boolean allowUserInput;
    private final ObservableBooleanValue syncedBase;

    public IdentitySelectComp(
            ObjectProperty<DataStoreEntryRef<IdentityStore>> selectedReference,
            Property<String> inPlaceUser,
            Property<SecretRetrievalStrategy> password,
            Property<SshIdentityStrategy> identityStrategy,
            boolean allowUserInput,
            ObservableBooleanValue syncedBase) {
        this.selectedReference = selectedReference;
        this.inPlaceUser = inPlaceUser;
        this.password = password;
        this.identityStrategy = identityStrategy;
        this.allowUserInput = allowUserInput;
        this.syncedBase = syncedBase;
    }

    private void addNamedIdentity() {
        var pass = OptionalEncryptedValue.of(
                password.getValue() != null ? password.getValue() : new SecretNoneStrategy(),
                DataStoreAccessScope.encryption());
        var ssh = OptionalEncryptedValue.of(
                identityStrategy.getValue() != null ? identityStrategy.getValue() : new NoIdentityStrategy(),
                DataStoreAccessScope.encryption());

        if (DataStorageSyncHandler.getInstance().getSettings().isEnabled() && syncedBase.get()) {
            var id = SyncedIdentityStore.builder()
                    .username(inPlaceUser.getValue())
                    .password(pass)
                    .sshIdentity(ssh)
                    .build();
            showIdentityCreation(id);
            return;
        }

        var id = LocalIdentityStore.builder()
                .username(inPlaceUser.getValue())
                .password(pass)
                .sshIdentity(ssh)
                .build();
        showIdentityCreation(id);
    }

    private void showIdentityCreation(IdentityStore store) {
        StoreCreationDialog.showCreation(
                null,
                store,
                DataStoreCreationCategory.IDENTITY,
                dataStoreEntry -> {
                    PlatformThread.runLaterIfNeeded(() -> {
                        applyRef(dataStoreEntry.ref());
                    });
                },
                false);
    }

    private void editNamedIdentity() {
        var id = selectedReference.get();
        if (id == null || id.get().getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
            return;
        }

        if (DataStorage.get().getEffectiveReadOnlyState(id.get())) {
            ErrorEventFactory.fromMessage("Unable to edit " + id.get().getName() + " as it is read-only")
                    .expected()
                    .handle();
            return;
        }

        StoreCreationDialog.showEdit(id.get(), id.get().getStore(), true, false, ignored -> {
            PlatformThread.runLaterIfNeeded(() -> {
                selectedReference.set(null);
                selectedReference.set(id);
            });
        });
    }

    @Override
    public HBox createSimple() {
        ObservableValue<LabelGraphic> icon = Bindings.createObjectBinding(
                () -> {
                    return selectedReference.get() != null
                            ? new LabelGraphic.IconGraphic("mdi2a-account-edit")
                            : new LabelGraphic.IconGraphic("mdi2a-account-multiple-plus");
                },
                selectedReference);
        var addButton = new ButtonComp(null, icon, () -> {
            if (selectedReference.get() != null) {
                editNamedIdentity();
            } else {
                addNamedIdentity();
            }
        });
        addButton.describe(d -> d.name(Bindings.createStringBinding(
                () -> AppI18n.get(selectedReference.get() != null ? "identityEdit" : "addReusableIdentity"),
                selectedReference,
                AppI18n.activeLanguage())));

        var nodes = new ArrayList<BaseRegionBuilder<?, ?>>();
        nodes.add(createComboBox());
        nodes.add(addButton);
        var layout = new InputGroupComp(nodes).setMainReference(0).apply(struc -> struc.setFillHeight(true));

        layout.apply(struc -> {
            struc.focusedProperty().addListener((observable, oldValue, newValue) -> {
                Platform.runLater(() -> {
                    struc.getChildren().getFirst().requestFocus();
                });
            });
        });

        return layout.build();
    }

    private static String formatName(DataStoreEntry storeEntry) {
        if (storeEntry.getValidity() == DataStoreEntry.Validity.LOAD_FAILED) {
            return storeEntry.getName();
        }

        // The provider ids of all identity types are also their translation keys
        var suffix = AppI18n.get(storeEntry.getProvider().getId());
        var restricted = storeEntry.getAccessScope().isAccessSubRestricted();
        var restrictedSuffix = restricted ? " [" + AppI18n.get("restrictedAccess") + "]" : "";
        return storeEntry.getName() + " [" + suffix + "]" + restrictedSuffix;
    }

    private static void fillMap(Map<String, DataStoreEntryRef<IdentityStore>> map) {
        map.clear();
        for (DataStoreEntry storeEntry : DataStorage.get().getStoreEntries()) {
            if (storeEntry.getValidity().isUsable() && storeEntry.getStore() instanceof IdentityStore) {
                map.put(formatName(storeEntry), storeEntry.ref());
            }
        }
    }

    private void applyRef(DataStoreEntryRef<IdentityStore> newRef) {
        this.selectedReference.setValue(newRef);
    }

    private BaseRegionBuilder<?, ?> createComboBox() {
        var map = new LinkedHashMap<String, DataStoreEntryRef<IdentityStore>>();
        fillMap(map);
        Runnable updateMap = () -> fillMap(map);

        Listeners.listenListWeak(map, StoreViewState.get().getAllEntries().getList(), (m, ignored) -> fillMap(m));

        selectedReference.addListener((observable, oldValue, newValue) -> {
            updateMap.run();
        });

        var prop = new SimpleStringProperty();
        if (inPlaceUser.getValue() != null) {
            prop.setValue(inPlaceUser.getValue());
        } else if (selectedReference.getValue() != null) {
            prop.setValue(formatName(selectedReference.getValue().get()));
        }

        prop.addListener((observable, oldValue, newValue) -> {
            var newRef = map.get(newValue);

            // Ugly fix to handle selection of an entry with the same name as another
            // Using the map would lead the sometimes selecting the wrong one
            var sameName = selectedReference.getValue() != null
                    && formatName(selectedReference.get().get()).equals(newValue);
            if (!sameName) {
                applyRef(newRef);
            }

            if (newRef == null) {
                inPlaceUser.setValue(newValue);
            } else {
                inPlaceUser.setValue(null);
            }
        });

        selectedReference.addListener((observable, oldValue, newValue) -> {
            if (newValue != null) {
                PlatformThread.runLaterIfNeeded(() -> {
                    var s = formatName(newValue.get());
                    prop.setValue(s);
                });
            } else {
                prop.setValue(null);
            }
        });

        // Clear old state of in-place identity
        selectedReference.addListener((observable, oldValue, newValue) -> {
            if (newValue != null) {
                PlatformThread.runLaterIfNeeded(() -> {
                    password.setValue(null);
                    identityStrategy.setValue(null);
                });
            }
        });

        var combo = new ComboTextFieldComp(
                prop, FXCollections.observableList(map.keySet().stream().toList()), () -> {
                    return new ListCell<>();
                });
        combo.apply(struc -> struc.setEditable(allowUserInput));
        combo.style(Styles.LEFT_PILL);

        combo.apply(struc -> {
            var binding = Bindings.createStringBinding(
                    () -> {
                        if (selectedReference.get() != null) {
                            return selectedReference.get().get().getName();
                        }

                        return AppI18n.get("defineNewIdentityOrSelect");
                    },
                    AppI18n.activeLanguage(),
                    selectedReference);
            struc.promptTextProperty().bind(binding);
        });

        combo.apply(struc -> {
            struc.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (event.getCode() == KeyCode.ESCAPE && !allowUserInput) {
                    selectedReference.setValue(null);
                    prop.setValue(null);
                    event.consume();
                }
            });
        });

        combo.setSkinFactory(struc -> {
            var popover = new StoreChoicePopover<>(
                    null,
                    selectedReference,
                    IdentityStore.class,
                    ref -> !GroupIdentityStore.isExclusivelyHeld(ref),
                    StoreViewState.get().getAllIdentitiesCategory(),
                    null,
                    true,
                    "selectIdentity",
                    "noCompatibleIdentity",
                    DataStoreCreationCategory.IDENTITY);

            popover.withPopover(po -> {
                ((Region) po.getContentNode()).setMaxHeight(350);
                po.showingProperty().addListener((o, oldValue, newValue) -> {
                    if (!newValue) {
                        struc.hide();
                    }
                });
            });

            return new ComboBoxListViewSkin<>(struc) {
                @Override
                public void show() {
                    popover.show(struc);
                }

                @Override
                public void hide() {
                    popover.hide();
                }
            };
        });

        combo.apply(struc -> {
            struc.setOnKeyPressed(event -> {
                if (!event.getCode().equals(KeyCode.ENTER)) {
                    return;
                }

                if (inPlaceUser.getValue() != null) {
                    return;
                }

                struc.show();
                event.consume();
            });
        });

        combo.apply(struc -> {
            struc.getEditor().focusedProperty().addListener((observable, oldValue, newValue) -> {
                if (newValue && selectedReference.get() != null) {
                    Platform.runLater(() -> {
                        if (struc.isShowing()) {
                            return;
                        }

                        struc.getEditor().selectAll();
                    });
                }
            });
        });

        var clearButton = new IconButtonComp("mdi2c-close", () -> {
            selectedReference.setValue(null);
            inPlaceUser.setValue(null);
        });
        clearButton.describe(d -> d.nameKey("clear"));
        clearButton.style(Styles.FLAT);
        clearButton.hide(selectedReference.isNull());
        clearButton.apply(struc -> {
            struc.setOpacity(0.7);
            struc.getStyleClass().add("clear-button");
            AppFontSizes.xs(struc);
            AnchorPane.setRightAnchor(struc, 30.0);
            AnchorPane.setTopAnchor(struc, 3.0);
            AnchorPane.setBottomAnchor(struc, 3.0);
        });

        var stack = new AnchorComp(List.of(combo, clearButton));
        stack.style("identity-select-comp");
        stack.hgrow();
        stack.apply(struc -> {
            var comboRegion = (Region) struc.getChildren().getFirst();
            struc.prefWidthProperty().bind(comboRegion.prefWidthProperty());
            struc.prefHeightProperty().bind(comboRegion.prefHeightProperty());
            AnchorPane.setLeftAnchor(comboRegion, 0.0);
            AnchorPane.setRightAnchor(comboRegion, 0.0);
            struc.focusedProperty().addListener((observable, oldValue, newValue) -> {
                if (newValue) {
                    struc.getChildren().getFirst().requestFocus();
                }
            });
        });

        return stack;
    }
}
