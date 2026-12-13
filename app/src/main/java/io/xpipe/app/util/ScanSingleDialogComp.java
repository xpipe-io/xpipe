package io.xpipe.app.util;

import io.xpipe.app.comp.base.ModalOverlayContentComp;
import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.ShellStore;

import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.layout.Region;

import lombok.Getter;

class ScanSingleDialogComp extends ModalOverlayContentComp {

    private final DataStoreEntryRef<ShellStore> initialStore;
    private final ObjectProperty<DataStoreEntryRef<ShellStore>> entry;

    @Getter
    private final ScanDialogBase base;

    @SuppressWarnings("unchecked")
    ScanSingleDialogComp(DataStoreEntryRef<ShellStore> entry, ScanDialogAction action) {
        this.initialStore = entry;
        this.entry = new SimpleObjectProperty<>(entry);

        ObservableList<DataStoreEntryRef<ShellStore>> list = FXCollections.observableArrayList();
        this.entry.subscribe(v -> {
            if (v != null) {
                list.setAll(v);
            } else {
                list.clear();
            }
        });
        this.base = new ScanDialogBase(
                true,
                () -> {
                    var modal = getModalOverlay();
                    if (initialStore != null && modal != null) {
                        modal.close();
                    }
                },
                action,
                list,
                false);
    }

    void finish() {
        try {
            base.finish();
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
    }

    BooleanProperty getBusy() {
        return base.getBusy();
    }

    @Override
    protected Region createSimple() {
        var list = base.createComp();
        var b = new OptionsBuilder()
                .name("scanAlertChoiceHeader")
                .description("scanAlertChoiceHeaderDescription")
                .documentationLink(DocumentationLink.CONNECTION_SEARCH)
                .addComp(new StoreChoiceComp<>(
                                null,
                                entry,
                                ShellStore.class,
                                null,
                                StoreViewState.get().getAllConnectionsCategory(),
                                DataStoreCreationCategory.HOST)
                        .disable(base.getBusy().or(new ReadOnlyBooleanWrapper(initialStore != null))))
                .name("scanAlertHeader")
                .description("scanAlertHeaderDescription")
                .addComp(list.vgrow())
                .buildComp()
                .prefWidth(500)
                .prefHeight(680);
        return b.build();
    }
}
