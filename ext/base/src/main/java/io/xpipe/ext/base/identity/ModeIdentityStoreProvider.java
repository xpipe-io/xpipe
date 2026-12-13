package io.xpipe.ext.base.identity;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.HorizontalComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreCreationModel;
import io.xpipe.app.hub.entry.StoreEntryBadge;
import io.xpipe.app.hub.entry.StoreEntryInformation;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreListChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.hub.section.StoreSection;
import io.xpipe.app.identity.IdentityMode;
import io.xpipe.app.platform.MenuHelper;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreCategory;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.util.GuiDialog;
import io.xpipe.app.util.ObservableSubscriber;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;
import javafx.css.Size;
import javafx.css.SizeUnits;
import javafx.scene.control.CheckMenuItem;

import atlantafx.base.theme.Styles;
import atlantafx.base.theme.Tweaks;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public class ModeIdentityStoreProvider extends GroupIdentityStoreProvider {

    @Override
    public boolean allowCreation() {
        return IdentityMode.getAll().size() > 1
                && DataStorage.get().getStoreEntries().stream().anyMatch(e -> e.getStore() instanceof IdentityStore);
    }

    @Override
    public GuiDialog guiDialog(StoreCreationModel model, Property<DataStore> store) {
        ModeIdentityStore st = (ModeIdentityStore) store.getValue();

        var identities = createIdentityList(st);
        var exclusive = new SimpleObjectProperty<>(st.getExclusive());
        var modes = new SimpleObjectProperty<Map<String, UUID>>(
                st.getModes() != null ? Map.copyOf(st.getModes()) : Map.of());
        var listUpdate = new ObservableSubscriber();

        Runnable syncModes = () -> {
            var uuids = identities.stream().map(ref -> ref.get().getUuid()).toList();
            var changed = new HashMap<>(modes.get());
            changed.values().retainAll(uuids);
            changed.keySet().removeIf(id -> !ModeIdentityStore.isKnownMode(id));
            // The default mode is required, so give it to the first identity if nothing else has it
            if (!changed.containsKey(IdentityMode.DEFAULT.getId())) {
                identities.stream()
                        .filter(ref -> !isInaccessible(ref))
                        .findFirst()
                        .ifPresent(ref -> changed.put(IdentityMode.DEFAULT.getId(), ref.get().getUuid()));
            }
            if (!changed.equals(modes.get())) {
                modes.set(Map.copyOf(changed));
            }
        };
        syncModes.run();
        identities.addListener((observable, oldValue, newValue) -> syncModes.run());

        var choice =
                new StoreListChoiceComp<>(
                        identities,
                        IdentityStore.class,
                        ref -> !isSelfOrContainsSelf(ref, model.getExistingEntry())
                                && !identities.contains(ref)
                                && !GroupIdentityStore.isExclusivelyHeld(ref),
                        StoreViewState.get().getAllIdentitiesCategory(),
                        DataStoreCreationCategory.IDENTITY) {

                    @Override
                    protected ObservableValue<String> getName(DataStoreEntryRef<IdentityStore> ref) {
                        return Bindings.createStringBinding(
                                () -> {
                                    var uuid = ref.get().getUuid();
                                    var suffix = isInaccessible(ref) ? " (" + AppI18n.get("inaccessible") + ")" : "";
                                    var assigned = ModeIdentityStore.getShownModes(modes.get()).stream()
                                            .filter(mode -> uuid.equals(modes.get().get(mode.getId())))
                                            .map(mode -> mode.getDisplayName().getValue())
                                            .collect(Collectors.joining(", "));
                                    return ref.get().getName() + suffix
                                            + (assigned.isEmpty() ? "" : " [" + assigned + "]");
                                },
                                selectedList,
                                modes,
                                AppI18n.activeLanguage(),
                                listUpdate);
                    }

                    @Override
                    protected BaseRegionBuilder<?, ?> buildCustomButtons(DataStoreEntryRef<IdentityStore> ref) {
                        var mode = createModeButton(ref, modes);
                        var edit = createEditButton(ref, listUpdate);
                        return new HorizontalComp(List.of(mode, RegionBuilder.hspacer(5), edit));
                    }
                };
        // The order has no meaning as identities are picked by their mode
        choice.setReorderable(false);
        var options = new OptionsBuilder()
                .nameAndDescription("modeIdentityList")
                .addComp(choice, identities)
                .nameAndDescription("modeIdentityExclusive")
                .addToggle(exclusive)
                // The mode assignments have no own option, but changes still have to update the store
                .addProperty(modes)
                .bind(
                        () -> {
                            var uuids = new ArrayList<UUID>();
                            for (var identity : identities) {
                                uuids.add(identity.get().getUuid());
                            }

                            return ModeIdentityStore.builder()
                                    .identities(uuids)
                                    .modes(new HashMap<>(modes.get()))
                                    .exclusive(exclusive.get())
                                    .build();
                        },
                        store);
        return new GuiDialog(options);
    }

    private BaseRegionBuilder<?, ?> createModeButton(
            DataStoreEntryRef<IdentityStore> ref, ObjectProperty<Map<String, UUID>> modes) {
        var uuid = ref.get().getUuid();
        var menu = MenuHelper.createMenuButton();
        var icon = new FontIcon("mdi2a-account-switch-outline");
        menu.setGraphic(icon);
        // Same icon size as the other icon buttons
        menu.fontProperty().subscribe(f -> icon.setIconSize((int) new Size(f.getSize(), SizeUnits.PT).pixels()));

        // The available modes can change, so build the items when the menu is opened
        menu.setOnShowing(e -> {
            menu.getItems().clear();
            for (var mode : ModeIdentityStore.getShownModes(modes.get())) {
                var item = new CheckMenuItem(null, new FontIcon(mode.getIcon()));
                item.textProperty().bind(mode.getDisplayName());
                var owner = modes.get().get(mode.getId());
                item.setSelected(uuid.equals(owner));
                // Each mode can only be used by one identity
                item.setDisable(owner != null && !uuid.equals(owner));
                item.setOnAction(event -> {
                    var changed = new HashMap<>(modes.get());
                    if (item.isSelected()) {
                        changed.put(mode.getId(), uuid);
                    } else {
                        changed.remove(mode.getId());
                    }
                    modes.set(Map.copyOf(changed));
                });
                menu.getItems().add(item);
            }
            e.consume();
        });
        menu.getStyleClass().addAll(Styles.FLAT, Tweaks.NO_ARROW, "icon-button-comp");
        // AtlantaFX sets underline to true. This bugs out ikonli: https://github.com/kordamp/ikonli/issues/175
        menu.setUnderline(false);
        menu.setDisable(ref.get().getProvider() == null || isInaccessible(ref));
        return RegionBuilder.of(() -> menu).describe(d -> d.nameKey("identityModeAssignment"));
    }

    @Override
    public DataStore defaultStore(DataStoreCategory category) {
        return ModeIdentityStore.builder()
                .identities(new ArrayList<>())
                .modes(new HashMap<>())
                .build();
    }

    @Override
    public String getId() {
        return "modeIdentity";
    }

    @Override
    public List<Class<?>> getStoreClasses() {
        return List.of(ModeIdentityStore.class);
    }

    @Override
    public String summaryString(StoreEntryWrapper wrapper) {
        return isInSyncedCategory(wrapper.getEntry())
                ? AppI18n.get("syncedModeIdentity")
                : AppI18n.get("localModeIdentity");
    }

    @Override
    protected StoreEntryInformation buildIdentityInformation(StoreSection section) {
        var st = (ModeIdentityStore) section.getWrapper().getStore().getValue();
        var active = st.getEffective().orElse(null);
        if (active == null) {
            return StoreEntryInformation.of(StoreEntryBadge.ofFailure("None"));
        }

        return StoreEntryInformation.of(StoreEntryBadge.ofSetting(active.get().getName()));
    }
}
