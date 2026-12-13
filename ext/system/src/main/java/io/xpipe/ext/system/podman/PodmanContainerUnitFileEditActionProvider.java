package io.xpipe.ext.system.podman;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.util.FileOpener;
import io.xpipe.app.util.FilePath;

import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class PodmanContainerUnitFileEditActionProvider implements HubLeafProvider<PodmanContainerStore> {

    @Override
    public AbstractAction createAction(DataStoreEntryRef<PodmanContainerStore> ref) {
        return Action.builder().ref(ref).build();
    }

    @Override
    public ObservableValue<String> getName(DataStoreEntryRef<PodmanContainerStore> store) {
        return AppI18n.observable("editContainerUnitFile");
    }

    @Override
    public LabelGraphic getIcon(DataStoreEntryRef<PodmanContainerStore> store) {
        return new LabelGraphic.IconGraphic("mdi2f-file-document-edit");
    }

    @Override
    public Class<PodmanContainerStore> getApplicableClass() {
        return PodmanContainerStore.class;
    }

    @Override
    public boolean isApplicable(DataStoreEntryRef<PodmanContainerStore> o) {
        return o.getStore().getState().getSystemdUnit() != null;
    }

    @Override
    public String getId() {
        return "editPodmanContainerUnitFile";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<PodmanContainerStore> {

        @Override
        public boolean isMutation() {
            return true;
        }

        @Override
        public void executeImpl() throws Exception {
            var host = ref.getStore().getCmd().getStore().getHost();
            var unit = ref.getStore().getState().getSystemdUnit();
            var sc = host.getStore().getOrStartSession();
            var view = ref.getStore().commandView(sc);
            var userUnit = view.isUserUnit(unit);

            // Quadlet units are generated from a source file, units created via podman generate systemd are not
            var path = view.queryUnitProperty(userUnit, unit, "SourcePath").orElse(null);
            if (path == null) {
                path = view.queryUnitProperty(userUnit, unit, "FragmentPath")
                        .orElseThrow(() -> ErrorEventFactory.expected(
                                new IllegalArgumentException("Unable to locate file of container unit " + unit)));
            }
            var file = FilePath.of(path);
            var elevate = !userUnit && !sc.view().isRoot();
            FileOpener.openString(file.getFileName(), file.getFileName(), sc.view().readTextFile(file), s -> {
                try {
                    if (elevate) {
                        try (var elevated = ProcModuleProvider.get()
                                .elevated(host)
                                .getStore()
                                .standaloneControl()
                                .start()) {
                            elevated.view().writeTextFile(file, s);
                        }
                    } else {
                        sc.view().writeTextFile(file, s);
                    }
                    view.systemctl(userUnit, b -> b.add("daemon-reload")).execute();
                } catch (Exception e) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            });
        }
    }
}
