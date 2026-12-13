package io.xpipe.app.hub.action.impl;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.action.BatchHubProvider;
import io.xpipe.app.hub.action.HubAgentMode;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.hub.action.StoreActionCategory;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

public class OpenHubMenuLeafProvider implements HubLeafProvider<DataStore>, BatchHubProvider<DataStore> {

    @Override
    public boolean requiresValidStore() {
        return true;
    }

    @Override
    public StoreActionCategory getCategory() {
        return StoreActionCategory.OPEN;
    }

    @Override
    public boolean isApplicable(DataStoreEntryRef<DataStore> o) {
        return o.get().getValidity().isUsable() && (o.get().getProvider().launch(o.get()) != null);
    }

    @Override
    public ObservableValue<String> getName(DataStoreEntryRef<DataStore> store) {
        var normal = AppI18n.observable(store.getStore() instanceof ShellStore ? "openTerminal" : "open");
        return HubAgentMode.supportsAgent(store) ? HubAgentMode.name(store, normal, "launchAgent") : normal;
    }

    @Override
    public LabelGraphic getIcon(DataStoreEntryRef<DataStore> store) {
        return new LabelGraphic.IconGraphic("mdi2c-console");
    }

    @Override
    public Class<DataStore> getApplicableClass() {
        return DataStore.class;
    }

    @Override
    public String getId() {
        return "open";
    }

    @Override
    public boolean isDefault() {
        return true;
    }

    @Override
    public ObservableValue<String> getName() {
        // Only call it a terminal if it opens one for all selected entries
        var selection = StoreViewState.get().getEffectiveBatchModeSelection().getList();
        var allShells = Bindings.createBooleanBinding(
                () -> !selection.isEmpty()
                        && selection.stream()
                                .allMatch(w -> w.getEntry().getStore() instanceof ShellStore),
                selection);
        return allShells.flatMap(shells -> AppI18n.observable(shells ? "openTerminal" : "open"));
    }

    @Override
    public boolean isAvailable() {
        // Agent mode only offers a joined agent session for multiple systems
        return !HubAgentMode.isActive();
    }

    @Override
    public LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2c-console");
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<DataStore> {

        @Override
        public void executeImpl() throws Exception {
            if (HubAgentMode.launchesAgent(ref)) {
                HubAgentMode.launch(List.of(ref));
                return;
            }

            var r = ref.get().getProvider().launch(ref.get());
            if (r == null) {
                return;
            }

            r.run();

            // Terminal launching is done async, so to show the busy marker, just wait here
            ThreadHelper.sleep(1000);
        }
    }
}
