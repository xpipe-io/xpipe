package io.xpipe.app.ext;

import io.xpipe.app.core.AppProperties;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.ServiceLoader;
import java.util.function.Consumer;

public interface ModuleLayerLoader {

    static void loadAll(ModuleLayer layer, Consumer<Throwable> errorHandler) {
        var minimal = AppProperties.get().getRunMode().isMinimal();
        var loaded = ServiceLoader.load(layer, ModuleLayerLoader.class);
        loaded.stream().forEach(provider -> {
            try {
                // Check the type first so that loaders which are skipped are not instantiated
                if (minimal && !provider.type().isAnnotationPresent(InitForCli.class)) {
                    return;
                }

                provider.get().init(layer);
            } catch (Throwable t) {
                errorHandler.accept(t);
            }
        });
    }

    default void init(ModuleLayer layer) {}

    // Marks loaders that are also initialized in minimal run modes like the CLI
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface InitForCli {}
}
