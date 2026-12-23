package io.xpipe.ext.base.script;

import io.xpipe.app.action.ActionProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class RunBackgroundScriptActionProvider implements ActionProvider {

    @Override
    public String getId() {
        return "runBackgroundScript";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<ShellStore> {

        private final DataStoreEntryRef<ScriptStore> scriptStore;

        @Override
        public void executeImpl() throws Exception {
            var sc = ref.getStore().getOrStartSession();
            var script = scriptStore.getStore().assembleScriptChain(sc, false);
            if (script != null) {
                sc.command(script)
                        .withExceptionConverter(ErrorEventFactory::expected)
                        .execute();
            }
        }

        @Override
        public boolean isMutation() {
            return true;
        }
    }
}
