package io.xpipe.ext.system.podman;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.action.HubAgentMode;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.terminal.TerminalExitBehavior;
import io.xpipe.app.terminal.TerminalLaunch;

import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class PodmanContainerLogsActionProvider implements HubLeafProvider<PodmanContainerStore> {

    @Override
    public AbstractAction createAction(DataStoreEntryRef<PodmanContainerStore> ref) {
        return Action.builder().ref(ref).build();
    }

    @Override
    public ObservableValue<String> getName(DataStoreEntryRef<PodmanContainerStore> store) {
        return HubAgentMode.name(store, AppI18n.observable("containerLogs"), "analyzeLogs");
    }

    @Override
    public LabelGraphic getIcon(DataStoreEntryRef<PodmanContainerStore> store) {
        return new LabelGraphic.IconGraphic("mdi2v-view-list-outline");
    }

    @Override
    public Class<PodmanContainerStore> getApplicableClass() {
        return PodmanContainerStore.class;
    }

    @Override
    public String getId() {
        return "openPodmanContainerLogs";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<PodmanContainerStore> {

        @Override
        public void executeImpl() throws Exception {
            var d = ref.getStore();
            var host = d.getCmd().getStore().getHost();
            var view = d.commandView(host.getStore().getOrStartSession());
            if (HubAgentMode.launchesAgent(host)) {
                HubAgentMode.launchLogs(
                        host,
                        "the Podman container \"" + d.getContainerName() + "\"",
                        view.followLogs(d.getContainerName()));
                return;
            }

            TerminalLaunch.builder()
                    .exitBehavior(TerminalExitBehavior.pause())
                    .entry(ref.get())
                    .title("Logs")
                    .command(view.logs(d.getContainerName()))
                    .launch();
        }
    }
}
