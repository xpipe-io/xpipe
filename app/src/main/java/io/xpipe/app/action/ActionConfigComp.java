package io.xpipe.app.action;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.hub.action.BatchStoreAction;
import io.xpipe.app.hub.action.MultiStoreAction;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.list.StoreListChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;

import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.scene.layout.Region;

public class ActionConfigComp extends SimpleRegionBuilder {

    private final Property<AbstractAction> action;

    public ActionConfigComp(Property<AbstractAction> action) {
        this.action = action;
    }

    @Override
    protected Region createSimple() {
        var options = new OptionsBuilder();
        options.nameAndDescription("actionStore")
                .addComp(createChooser())
                .nameAndDescription("actionStores")
                .addComp(createMultiChooser());
        options.nameAndDescription("actionConfiguration").addComp(createTextArea());
        return options.build();
    }

    @SuppressWarnings("unchecked")
    private BaseRegionBuilder<?, ?> createMultiChooser() {
        var listProp = new SimpleListProperty<DataStoreEntryRef<DataStore>>(FXCollections.observableArrayList());
        if (action.getValue() instanceof BatchStoreAction<?> ba) {
            listProp.setAll(((BatchStoreAction<DataStore>) ba).getRefs());
        } else if (action.getValue() instanceof MultiStoreAction<?> ma) {
            listProp.setAll(((MultiStoreAction<DataStore>) ma).getRefs());
        } else {
            listProp.clear();
        }

        listProp.addListener((obs, o, n) -> {
            // An action without any refs can't be serialized, which is why the last one can't be removed
            if (n.isEmpty()) {
                return;
            }

            if (action.getValue() instanceof BatchStoreAction<?> ba) {
                action.setValue(((BatchStoreAction<DataStore>) ba).withRefs(n));
            } else if (action.getValue() instanceof MultiStoreAction<?> ma) {
                action.setValue(((MultiStoreAction<DataStore>) ma).withRefs(n));
            }
        });

        var choice = new StoreListChoiceComp<>(
                null,
                listProp,
                DataStore.class,
                ref -> ActionJacksonMapper.isApplicable(action.getValue().getProvider(), ref.get()),
                StoreViewState.get().getAllConnectionsCategory(),
                null);
        choice.setAllowEmpty(false);
        choice.hide(BindingsHelper.map(
                action, v -> !(v instanceof BatchStoreAction<?> || v instanceof MultiStoreAction<?>)));
        choice.maxHeight(450);
        return choice;
    }

    @SuppressWarnings("unchecked")
    private BaseRegionBuilder<?, ?> createChooser() {
        var singleProp = new SimpleObjectProperty<DataStoreEntryRef<DataStore>>();
        var s = action.getValue() instanceof StoreAction<?> sa ? sa.getRef() : null;
        singleProp.set((DataStoreEntryRef<DataStore>) s);

        singleProp.addListener((obs, o, n) -> {
            if (action.getValue() instanceof StoreAction<?> sa && n != null) {
                action.setValue(sa.withRef(n.asNeeded()));
            }
        });

        var choice = new StoreChoiceComp<>(
                null,
                singleProp,
                DataStore.class,
                ref -> ActionJacksonMapper.isApplicable(action.getValue().getProvider(), ref.get()),
                StoreViewState.get().getAllConnectionsCategory(),
                null)
                .clearable(false);
        choice.hide(singleProp.isNull());
        return choice;
    }

    private BaseRegionBuilder<?, ?> createTextArea() {
        var config = new SimpleStringProperty();
        var s = action.getValue() instanceof SerializableAction sa ? sa.toConfigNode() : null;
        config.set(s != null && s.size() > 0 ? s.toPrettyString() : null);

        config.addListener((obs, o, n) -> {
            if (action.getValue() instanceof SerializableAction aa && n != null) {
                var with = aa.withConfigString(n);
                if (with.isPresent()) {
                    action.setValue(with.get());
                }
            }
        });

        var area = new IntegratedTextAreaComp(config, "action", new ReadOnlyStringWrapper("json"), true);
        area.hide(config.isNull());
        return area;
    }
}
