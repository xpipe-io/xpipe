package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.util.GlobalTimer;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableValue;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class LoadingOverlayComp extends RegionBuilder<StackPane> {

    private final BaseRegionBuilder<?, ?> comp;
    private final ObservableValue<Boolean> loading;
    private final boolean showIcon;

    public LoadingOverlayComp(BaseRegionBuilder<?, ?> comp, ObservableValue<Boolean> loading, boolean showIcon) {
        this.comp = comp;
        this.loading = loading;
        this.showIcon = showIcon;
    }

    @Override
    public StackPane createSimple() {
        var r = comp.build();
        var stack = new StackPane(r);
        // The overlay is only created once it is shown for the first time
        var overlay = new AtomicReference<StackPane>();
        Consumer<Boolean> show = visible -> {
            if (overlay.get() == null) {
                if (!visible) {
                    return;
                }

                overlay.set(createOverlay(r));
                stack.getChildren().add(overlay.get());
            }
            overlay.get().setVisible(visible);
            overlay.get().setManaged(visible);
        };
        show.accept(this.loading.getValue());

        Listeners.attachWithScene(stack, this.loading, newValue -> {
            // Reduce flickering for consecutive loads
            if (!newValue) {
                // Always schedule this, as showing the overlay might already be queued even if it doesn't exist yet
                GlobalTimer.delay(() -> {
                    if (!LoadingOverlayComp.this.loading.getValue()) {
                        Platform.runLater(() -> {
                            show.accept(false);
                        });
                    }
                }, Duration.ofMillis(500));
            } else {
                GlobalTimer.delay(() -> {
                    if (LoadingOverlayComp.this.loading.getValue()) {
                        Platform.runLater(() -> {
                            show.accept(true);
                        });
                    }
                }, Duration.ofMillis(50));
            }
        });

        stack.prefWidthProperty().bind(r.prefWidthProperty());
        stack.prefHeightProperty().bind(r.prefHeightProperty());

        return stack;
    }

    private StackPane createOverlay(Region r) {
        var loadingOverlay = new StackPane();
        if (showIcon) {
            var loading = new LoadingIconComp(this.loading, AppFontSizes::title).build();
            loading.prefWidthProperty()
                    .bind(Bindings.createDoubleBinding(
                            () -> {
                                return Math.min(r.getHeight() - 20, 50);
                            },
                            r.heightProperty()));
            loading.prefHeightProperty().bind(loading.prefWidthProperty());
            loading.managedProperty().bind(loading.visibleProperty());
            loadingOverlay.getChildren().add(loading);
        }
        loadingOverlay.getStyleClass().add("loading-comp");
        return loadingOverlay;
    }
}
