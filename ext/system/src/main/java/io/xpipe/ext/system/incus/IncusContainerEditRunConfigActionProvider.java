package io.xpipe.ext.system.incus;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.browser.file.BrowserFileOpener;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.util.FilePath;

import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class IncusContainerEditRunConfigActionProvider implements HubLeafProvider<IncusContainerStore> {

    @Override
    public AbstractAction createAction(DataStoreEntryRef<IncusContainerStore> ref) {
        return Action.builder().ref(ref).build();
    }

    @Override
    public boolean requiresValidStore() {
        return false;
    }

    @Override
    public ObservableValue<String> getName(DataStoreEntryRef<IncusContainerStore> store) {
        return AppI18n.observable("editRunConfiguration");
    }

    @Override
    public LabelGraphic getIcon(DataStoreEntryRef<IncusContainerStore> store) {
        return new LabelGraphic.IconGraphic("mdi2m-movie-edit");
    }

    @Override
    public Class<IncusContainerStore> getApplicableClass() {
        return IncusContainerStore.class;
    }

    @Override
    public String getId() {
        return "editIncusContainerRunConfig";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<IncusContainerStore> {

        @Override
        public void executeImpl() throws Exception {
            var d = ref.getStore();
            var entry = d.view().queryContainerState(d.getContainerName());
            if (entry.isPresent() && entry.get().isVirtualMachine()) {
                throw ErrorEventFactory.expected(new IllegalStateException(
                        "Run configuration files are only available for containers, not virtual machines"));
            }

            var elevatedRef = ProcModuleProvider.get()
                    .elevated(d.getInstall().getStore().getHost().get().ref());
            var project = d.getProjectName();
            var runName = project != null && !project.equals("default")
                    ? project + "_" + d.getContainerName()
                    : d.getContainerName();
            var file = FilePath.of("/run/incus", runName, "lxc.conf");
            var model = BrowserFullSessionModel.DEFAULT.openFileSystemSync(
                    elevatedRef, null, m -> file.getParent(), null, true);
            var found = model.findFile(file);
            if (found.isEmpty()) {
                throw ErrorEventFactory.expected(new IllegalStateException(
                        "Run configuration file " + file + " not found"));
            }
            BrowserFileOpener.openInTextEditor(model, found.get());
        }

        @Override
        public boolean isMutation() {
            return true;
        }
    }
}
