package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.PlatformThread;

import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.layout.FlowPane;

public class FlowComp extends RegionBuilder<FlowPane> {

    private final ObservableList<BaseRegionBuilder<?, ?>> entries;

    public FlowComp(ObservableList<BaseRegionBuilder<?, ?>> entries) {
        this.entries = PlatformThread.sync(entries);
    }

    public RegionBuilder<FlowPane> gap(double hgap, double vgap) {
        return apply(struc -> {
            struc.setHgap(hgap);
            struc.setVgap(vgap);
        });
    }

    @Override
    public FlowPane createSimple() {
        var b = new FlowPane();
        b.getStyleClass().add("flow-comp");
        var nodes = DerivedObservableList.wrap(entries, false)
                .<Node>mapped(ab -> ab.build())
                .getList();
        var children = DerivedObservableList.wrap(b.getChildren(), true);
        // Only add and remove the changed nodes instead of rebuilding all of them
        nodes.subscribe(() -> children.setContent(nodes));
        BindingsHelper.preserve(b, nodes);
        children.setContent(nodes);
        b.setAlignment(Pos.CENTER_LEFT);
        // Let the parent shrink it so that the content wraps instead of overflowing
        b.setMinWidth(0);
        // Parents often query the pref height without a width, so wrap at the actual width
        b.prefWrapLengthProperty().bind(b.widthProperty());
        return b;
    }
}
