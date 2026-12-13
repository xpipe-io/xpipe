package io.xpipe.app.ext;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStoreEntry;

import javafx.beans.value.ObservableValue;

import lombok.AllArgsConstructor;
import lombok.Value;

import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

public abstract class ScanProvider {

    private static List<ScanProvider> ALL;

    public static List<ScanProvider> getAll() {
        return ALL;
    }

    public ScanOpportunity create(DataStoreEntry entry, ShellControl sc) throws Exception {
        return null;
    }

    public abstract void scan(DataStoreEntry entry, ShellControl sc) throws Throwable;

    public boolean requiresFullShell() {
        return true;
    }

    public static class Loader implements ModuleLayerLoader {

        @Override
        public void init(ModuleLayer layer) {
            ALL = ServiceLoader.load(layer, ScanProvider.class).stream()
                    .map(ServiceLoader.Provider::get)
                    .sorted(Comparator.comparing(
                            scanProvider -> scanProvider.getClass().getName()))
                    .collect(Collectors.toList());
        }
    }

    @Value
    @AllArgsConstructor
    public class ScanOpportunity {
        ObservableValue<String> name;
        boolean disabled;
        String licenseFeatureId;
        boolean defaultSelected;
        ScanProvider provider = ScanProvider.this;

        public ScanOpportunity(String nameKey, boolean disabled) {
            this(AppI18n.observable(nameKey), disabled, null, true);
        }

        public ScanOpportunity(String nameKey, boolean disabled, boolean defaultSelected) {
            this(AppI18n.observable(nameKey), disabled, null, defaultSelected);
        }

        public ScanOpportunity(String nameKey, boolean disabled, String licenseFeatureId) {
            this(AppI18n.observable(nameKey), disabled, licenseFeatureId, true);
        }

        public ScanOpportunity(ObservableValue<String> name, boolean disabled) {
            this(name, disabled, null, true);
        }
    }
}
