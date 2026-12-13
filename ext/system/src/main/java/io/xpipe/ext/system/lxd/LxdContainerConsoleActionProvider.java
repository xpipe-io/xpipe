package io.xpipe.ext.system.lxd;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.action.HubAgentMode;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.terminal.TerminalLaunch;

import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class LxdContainerConsoleActionProvider implements HubLeafProvider<LxdContainerStore> {

    @Override
    public AbstractAction createAction(DataStoreEntryRef<LxdContainerStore> ref) {
        return Action.builder().ref(ref).build();
    }

    @Override
    public boolean requiresValidStore() {
        return false;
    }

    @Override
    public ObservableValue<String> getName(DataStoreEntryRef<LxdContainerStore> store) {
        return HubAgentMode.name(store, AppI18n.observable("serialConsole"), "useConsoleWithAgent");
    }

    @Override
    public LabelGraphic getIcon(DataStoreEntryRef<LxdContainerStore> store) {
        return new LabelGraphic.IconGraphic("mdi2c-console");
    }

    @Override
    public Class<LxdContainerStore> getApplicableClass() {
        return LxdContainerStore.class;
    }

    @Override
    public String getId() {
        return "openLxdContainerConsole";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<LxdContainerStore> {

        @Override
        public void executeImpl() throws Exception {
            var d = ref.getStore();
            var host = d.getCmd().getStore().getHost();
            if (HubAgentMode.launchesAgent(host)) {
                HubAgentMode.launchConsole(
                        ref,
                        host,
                        "the container " + DataStorage.get().getStoreEntryDisplayName(ref.get()),
                        sc -> d.view(sc).console(d.getName()));
                return;
            }

            var view = d.view();
            TerminalLaunch.builder()
                    .entry(ref.get())
                    .title("Console")
                    .command(view.console(d.getName()))
                    .launch();
        }
    }
}
