package io.xpipe.app.ext;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.action.ActionProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.webtop.WebtopAppListManager;

import lombok.SneakyThrows;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.LinkedHashMap;
import java.util.Map;

public class SetupToolActionProvider implements ActionProvider {

    @Override
    public String getId() {
        return "setupTool";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends AbstractAction {

        private final String type;

        @Override
        @SneakyThrows
        public void executeImpl() {
            var provider = CloudSetupProvider.byId(type);
            if (provider.isEmpty()) {
                throw ErrorEventFactory.expected(new IllegalArgumentException("Setup action not found: " + type));
            }

            var local = DataStorage.get().local();
            var sc = ((ShellStore) local.getStore()).getOrStartSession();
            var scan = provider.get().getScan();
            var op = scan.create(local, sc);

            if (op == null) {
                return;
            }

            if (op.isDisabled()) {
                var showedWebtopDialog = AppDistributionType.get() == AppDistributionType.WEBTOP
                        && provider.get().getWebtopApp() != null
                        && WebtopAppListManager.get().showDialogIfNeeded(provider.get().getWebtopApp());
                if (!showedWebtopDialog) {
                    provider.get().handleUnsupported();
                }
                return;
            }

            scan.scan(local, sc);
        }

        @Override
        public Map<String, String> toDisplayMap() {
            var map = new LinkedHashMap<String, String>();
            map.put("Action", getDisplayName());
            map.put("Type", type);
            return map;
        }
    }
}
