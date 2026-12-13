package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;

import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.platform.Listeners;
import javafx.beans.property.SimpleObjectProperty;
import javafx.scene.layout.Region;

public class ModalOverlayStackComp extends SimpleRegionBuilder {

    private final BaseRegionBuilder<?, ?> background;

    public ModalOverlayStackComp(BaseRegionBuilder<?, ?> background) {
        this.background = background;
    }

    @Override
    protected Region createSimple() {
        var current = background;
        for (var i = 0; i < AppDialog.MAX_SHOWN_OVERLAYS; i++) {
            current = buildModalOverlay(current, i);
        }
        return current.build();
    }

    private BaseRegionBuilder<?, ?> buildModalOverlay(BaseRegionBuilder<?, ?> current, int index) {
        var modalOverlays = AppDialog.getModalOverlaysRaw();
        var prop = new SimpleObjectProperty<>(modalOverlays.size() > index ? modalOverlays.get(index) : null);
        Listeners.listenListWeak(prop, modalOverlays, (p, list) -> {
            p.set(list.size() > index ? list.get(index) : null);
        });
        prop.addListener((observable, oldValue, newValue) -> {
            if (newValue == null) {
                AppDialog.hide(oldValue);
            }
        });
        var comp = new ModalOverlayComp(current, prop);
        comp.style("modal-overlay-stack-element");
        return comp;
    }
}
