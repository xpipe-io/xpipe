package io.xpipe.ext.base.identity;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.HorizontalComp;
import io.xpipe.app.comp.base.IconButtonComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreCreationModel;
import io.xpipe.app.hub.entry.StoreEntryBadge;
import io.xpipe.app.hub.entry.StoreEntryInformation;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreListChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.hub.section.StoreSection;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.*;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.util.GuiDialog;
import io.xpipe.app.util.ObservableSubscriber;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class MultiIdentityStoreProvider extends GroupIdentityStoreProvider {

    @Override
    public boolean allowCreation() {
        return DataStorage.get().getStoreEntries().stream().anyMatch(e -> e.getStore() instanceof IdentityStore);
    }

    @Override
    public GuiDialog guiDialog(StoreCreationModel model, Property<DataStore> store) {
        MultiIdentityStore st = (MultiIdentityStore) store.getValue();

        var identities = createIdentityList(st);
        var exclusive = new SimpleObjectProperty<>(st.getExclusive());

        var listUpdate = new ObservableSubscriber();
        var selected = new SimpleObjectProperty<>(st.getSelected().orElse(null));
        identities.addListener((observable, oldValue, newValue) -> {
            var hasActive = identities.contains(selected.get());
            if (!hasActive) {
                selected.set(identities.stream()
                        .filter(ref -> ref.get().getValidity().isUsable())
                        .findFirst()
                        .orElse(null));
                listUpdate.trigger();
            }
        });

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
                        var labelName = Bindings.createStringBinding(
                                () -> {
                                    var base = ref.get().getName();
                                    var active = ref.equals(selected.get());
                                    var inaccessible =
                                            !DataStorage.get().getStoreEntries().contains(ref.get());
                                    var suffix = active
                                            ? " (" + AppI18n.get("active") + ")"
                                            : inaccessible ? " (" + AppI18n.get("inaccessible") + ")" : "";
                                    return base + suffix;
                                },
                                selectedList,
                                AppI18n.activeLanguage(),
                                listUpdate);
                        return labelName;
                    }

                    @Override
                    protected BaseRegionBuilder<?, ?> buildCustomButtons(DataStoreEntryRef<IdentityStore> ref) {
                        var select = new IconButtonComp("mdi2c-check", () -> {
                            selected.set(ref);
                            listUpdate.trigger();
                        });
                        var inaccessible = !DataStorage.get().getStoreEntries().contains(ref.get());
                        select.disable(ref.get().getProvider() == null || inaccessible);
                        select.hide(selected.isEqualTo(ref));
                        select.describe(d -> d.nameKey("makeActive"));

                        var edit = createEditButton(ref, listUpdate);
                        return new HorizontalComp(List.of(select, RegionBuilder.hspacer(5), edit));
                    }
                };
        var options = new OptionsBuilder()
                .nameAndDescription("multiIdentityList")
                .addComp(choice, identities)
                .nameAndDescription("multiIdentityExclusive")
                .addToggle(exclusive)
                .bind(
                        () -> {
                            var all = new ArrayList<UUID>();
                            for (DataStoreEntryRef<IdentityStore> identity : identities) {
                                all.add(identity.get().getUuid());
                            }

                            return MultiIdentityStore.builder()
                                    .identities(all)
                                    .exclusive(exclusive.get())
                                    .build();
                        },
                        store);
        var dialog = new GuiDialog(options, entry -> {
            var finalStore = (MultiIdentityStore) entry.getStore();
            finalStore.select(selected.get());
        });
        return dialog;
    }

    @Override
    public DataStore defaultStore(DataStoreCategory category) {
        return MultiIdentityStore.builder().identities(new ArrayList<>()).build();
    }

    @Override
    public String getId() {
        return "multiIdentity";
    }

    @Override
    public List<Class<?>> getStoreClasses() {
        return List.of(MultiIdentityStore.class);
    }

    @Override
    public String summaryString(StoreEntryWrapper wrapper) {
        return isInSyncedCategory(wrapper.getEntry())
                ? AppI18n.get("syncedMultiIdentity")
                : AppI18n.get("localMultiIdentity");
    }

    @Override
    protected StoreEntryInformation buildIdentityInformation(StoreSection section) {
        var st = (MultiIdentityStore) section.getWrapper().getStore().getValue();
        var active = st.getSelected().orElse(null);
        if (active == null) {
            return StoreEntryInformation.of(StoreEntryBadge.ofFailure("None"));
        }

        var selection = StoreEntryBadge.ofSetting(active.get().getName());
        selection = selection != null
                ? selection.withAction(StoreEntryBadge.Action.providerMenu("multiIdentitySwitch"))
                : null;
        return StoreEntryInformation.of(selection);
    }
}
