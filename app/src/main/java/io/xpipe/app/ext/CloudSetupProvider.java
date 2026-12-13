package io.xpipe.app.ext;

import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.webtop.WebtopApp;

import java.util.*;

public interface CloudSetupProvider {

    static List<CloudSetupProvider> getAll() {
        return Loader.ALL;
    }

    static Optional<CloudSetupProvider> byId(String id) {
        return getAll().stream().filter(d -> d.getId().equalsIgnoreCase(id)).findAny();
    }

    String getId();

    String getNameKey();

    LabelGraphic getGraphic();

    ScanProvider getScan();

    WebtopApp getWebtopApp();

    default void handleUnsupported() {}

    class Loader implements ModuleLayerLoader {

        private static List<CloudSetupProvider> ALL = List.of();

        @Override
        public void init(ModuleLayer layer) {
            ALL = ServiceLoader.load(layer, CloudSetupProvider.class).stream()
                    .sorted(Comparator.comparing(p -> p.type().getModule().getName()))
                    .map(p -> p.get())
                    .toList();
        }
    }
}
