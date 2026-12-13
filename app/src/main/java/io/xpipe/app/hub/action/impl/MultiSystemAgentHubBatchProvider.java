package io.xpipe.app.hub.action.impl;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.action.BatchHubProvider;
import io.xpipe.app.hub.action.HubAgentMode;
import io.xpipe.app.hub.action.MultiStoreAction;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.RawShellSessionStore;

import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

public class MultiSystemAgentHubBatchProvider implements BatchHubProvider<RawShellSessionStore> {

    @Override
    public boolean isApplicable(DataStoreEntryRef<RawShellSessionStore> o) {
        return HubAgentMode.launchesAgent(o);
    }

    @Override
    public Class<RawShellSessionStore> getApplicableClass() {
        return RawShellSessionStore.class;
    }

    @Override
    public String getId() {
        return "multiSystemAgent";
    }

    @Override
    public ObservableValue<String> getName() {
        var agent = AppPrefs.get().agent().getValue();
        return AppI18n.observable("multiSystemAgent", agent != null ? agent.getDisplayName().getValue() : "?");
    }

    @Override
    public LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2r-robot-outline");
    }

    @Override
    public AbstractAction createBatchAction(List<DataStoreEntryRef<RawShellSessionStore>> refs) {
        return Action.builder().refs(refs).build();
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends MultiStoreAction<RawShellSessionStore> {

        @Override
        public void executeImpl() throws Exception {
            HubAgentMode.launch(getRefs());
        }
    }
}
