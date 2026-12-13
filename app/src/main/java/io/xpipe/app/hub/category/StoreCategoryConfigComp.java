package io.xpipe.app.hub.category;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.comp.base.PrettyImageHelper;
import io.xpipe.app.comp.base.ToggleGroupComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreCategoryConfig;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;

import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;

import lombok.AllArgsConstructor;

import java.util.LinkedHashMap;

@AllArgsConstructor
public class StoreCategoryConfigComp extends SimpleRegionBuilder {

    private final StoreCategoryWrapper wrapper;
    private final Property<DataStoreCategoryConfig> config;

    public static void show(StoreCategoryWrapper wrapper) {
        var config = new SimpleObjectProperty<>(wrapper.getCategory().getConfig());
        var comp = new StoreCategoryConfigComp(wrapper, config);
        comp.prefWidth(700);
        var modal = ModalOverlay.of(
                AppI18n.observable("categoryConfigTitle", wrapper.getName().getValue()),
                comp,
                new LabelGraphic.NodeGraphic(() -> PrettyImageHelper.ofFixedSize(wrapper.getIconFile(), 16, 16)
                        .build()));
        modal.addButton(ModalButton.cancel());
        modal.addButton(ModalButton.ok(() -> {
            wrapper.updateConfig(config.getValue());
        }));
        modal.show();
    }

    private RegionBuilder<?> createToggle(Property<Boolean> prop, Boolean inherited) {
        var map = new LinkedHashMap<Boolean, ObservableValue<String>>();
        map.put(Boolean.FALSE, AppI18n.observable("no"));
        map.put(
                null,
                AppI18n.observable("inherit", inherited != null && inherited ? AppI18n.get("yes") : AppI18n.get("no")));
        map.put(Boolean.TRUE, AppI18n.observable("yes"));
        var comp = new ToggleGroupComp<>(prop, new ReadOnlyObjectWrapper<>(map));
        return comp;
    }

    @Override
    protected Region createSimple() {
        var parents = DataStorage.get().getCategoryParentHierarchy(wrapper.getCategory());
        var parentConfig = parents.size() > 1
                ? DataStorage.get().getEffectiveCategoryConfig(parents.get(parents.size() - 2))
                : DataStoreCategoryConfig.empty();

        var c = config.getValue();
        var scripts = new SimpleObjectProperty<>(c.getDontAllowScripts());
        var confirm = new SimpleObjectProperty<>(c.getConfirmAllModifications());
        var disableAgentInteraction = new SimpleObjectProperty<>(c.getDisableAgentInteraction());
        var sync = new SimpleObjectProperty<>(c.getSync());
        var confirmConfigurationChanges = new SimpleObjectProperty<>(c.getConfirmAllConfigurationChanges());
        var identityRef = new SimpleObjectProperty<>(
                c.getDefaultIdentityStore() != null
                        ? DataStorage.get()
                                .getStoreEntryIfPresent(c.getDefaultIdentityStore())
                                .map(DataStoreEntry::ref)
                                .orElse(null)
                        : null);
        var gatewayRef = new SimpleObjectProperty<>(
                c.getDefaultGatewayStore() != null
                        ? DataStorage.get()
                                .getStoreEntryIfPresent(c.getDefaultGatewayStore())
                                .map(DataStoreEntry::ref)
                                .orElse(null)
                        : null);
        var connectionsCategory = wrapper.getRoot().equals(StoreViewState.get().getAllConnectionsCategory());

        var options = new OptionsBuilder();

        var specialCategorySync = !wrapper.getCategory().canShare();
        var syncDisable = !DataStorage.get().syncEnabled()
                || ((sync.getValue() == null || !sync.getValue())
                        && !wrapper.getCategory().canShare());
        options.title("sync")
                .sub(new OptionsBuilder()
                        .name(
                                specialCategorySync
                                        ? AppI18n.observable(
                                                "categorySyncSpecial",
                                                wrapper.getName().getValue())
                                        : AppI18n.observable("categorySync"))
                        .description("categorySyncDescription")
                        .addComp(createToggle(sync, parentConfig.getSync()), sync)
                        .disable(syncDisable));
        var restrictions = new OptionsBuilder()
                .nameAndDescription("categoryConfirmAllConfigurationChanges")
                .addComp(
                        createToggle(confirmConfigurationChanges, parentConfig.getConfirmAllConfigurationChanges()),
                        confirmConfigurationChanges);
        if (connectionsCategory) {
            restrictions
                    .nameAndDescription("categoryConfirmAllModifications")
                    .addComp(createToggle(confirm, parentConfig.getConfirmAllModifications()), confirm)
                    .nameAndDescription("categoryDisableScripts")
                    .addComp(createToggle(scripts, parentConfig.getDontAllowScripts()), scripts);
            if (AppPrefs.get().agent().getValue() != null || AppPrefs.get().enableMcpServer().get()) {
                restrictions
                        .nameAndDescription("categoryDisableAgentInteraction")
                        .addComp(
                                createToggle(disableAgentInteraction, parentConfig.getDisableAgentInteraction()), disableAgentInteraction);
            }
        }
        options.title("connectionHandling").sub(restrictions);

        if (connectionsCategory) {
            var defaults = new OptionsBuilder()
                    .nameAndDescription("categoryDefaultIdentity")
                    .addComp(
                            new StoreChoiceComp<>(
                                            null,
                                            identityRef,
                                            DataStore.class,
                                            null,
                                            StoreViewState.get().getAllIdentitiesCategory(),
                                            DataStoreCreationCategory.IDENTITY)
                                    .maxWidth(600),
                            identityRef)
                    .nameAndDescription("categoryDefaultGateway")
                    .addComp(
                            new StoreChoiceComp<>(
                                            null,
                                            gatewayRef,
                                            DataStore.class,
                                            null,
                                            StoreViewState.get().getAllConnectionsCategory(),
                                            DataStoreCreationCategory.HOST)
                                    .maxWidth(600),
                            gatewayRef);
            options.title("defaults").sub(defaults);
        }
        options.bind(
                () -> {
                    return new DataStoreCategoryConfig(
                            c.getColor(),
                            scripts.get(),
                            confirm.get(),
                            disableAgentInteraction.get(),
                            sync.get(),
                            confirmConfigurationChanges.get(),
                            identityRef.get() != null ? identityRef.get().get().getUuid() : null,
                            gatewayRef.get() != null ? gatewayRef.get().get().getUuid() : null);
                },
                config);
        var r = options.build();
        r.getStyleClass().add("category-config");
        var sp = new ScrollPane(r);
        sp.setFitToWidth(true);
        sp.prefHeightProperty().bind(r.heightProperty());
        return sp;
    }
}
