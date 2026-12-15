package io.xpipe.ext.system.podman;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.process.SystemState;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.util.FileOpener;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;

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
        var host = o.getStore().getCmd().getStore().getHost();
        return o.getStore().getState().getSystemdUnit() != null
                && host.get().getStorePersistentState() instanceof SystemState s
                && s.getOsType() == OsType.LINUX;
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
            var key = host.get().getUuid() + ":" + file;
            String content;
            if (elevate) {
                try (var elevated = ProcModuleProvider.get()
                        .elevated(host)
                        .getStore()
                        .standaloneControl()
                        .start()) {
                    content = elevated.view().readTextFile(file);
                }
            } else {
                content = sc.view().readTextFile(file);
            }
            FileOpener.openString(file.getFileName(), key, content, s -> {
                try {
                    var session = host.getStore().getOrStartSession();
                    if (elevate) {
                        try (var elevated = ProcModuleProvider.get()
                                .elevated(host)
                                .getStore()
                                .standaloneControl()
                                .start()) {
                            elevated.view().writeTextFile(file, s);
                        }
                    } else {
                        session.view().writeTextFile(file, s);
                    }
                    ref.getStore()
                            .commandView(session)
                            .systemctl(userUnit, b -> b.add("daemon-reload"))
                            .execute();
                } catch (Exception e) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            });
        }
    }
}
