package io.xpipe.ext.system.incus;

import io.xpipe.app.ext.ScanProvider;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;

public class IncusScanProvider extends ScanProvider {

    @Override
    public ScanOpportunity create(DataStoreEntry entry, ShellControl sc) throws Exception {
        if (sc.getOsType() != OsType.LINUX) {
            return null;
        }

        if (entry.getStore() instanceof IncusContainerStore) {
            return null;
        }

        // Some people symlink incus to lxc
        var where = sc.view().findProgram("incus");
        if (where.isPresent()) {
            var resolved = sc.getShellDialect()
                    .resolvePath(sc, where.get().toString())
                    .readStdoutIfPossible();
            if (resolved.isPresent()
                    && FilePath.of(resolved.get().strip()).getFileName().equals("lxc")) {
                return null;
            }
        }

        return new ScanOpportunity("incusContainers", !new IncusCommandView(sc).isSupported());
    }

    @Override
    public void scan(DataStoreEntry entry, ShellControl sc) {
        var e = DataStorage.get()
                .addStoreIfNotPresent(
                        entry,
                        "Incus containers",
                        IncusInstallStore.builder().host(entry.ref()).build());
        DataStorage.get().refreshChildren(e);
    }
}
