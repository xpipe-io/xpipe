package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.platform.LabelGraphic;

import javafx.geometry.Pos;
import javafx.scene.layout.StackPane;

public class IconTileComp extends RegionBuilder<StackPane> {

    private final LabelGraphic graphic;

    public IconTileComp(LabelGraphic graphic) {
        this.graphic = graphic;
    }

    @Override
    public StackPane createSimple() {
        var pane = new StackPane();
        if (graphic != null) {
            pane.getChildren().add(graphic.createGraphicNode());
        }
        pane.setAlignment(Pos.CENTER);
        pane.getStyleClass().add("icon-tile");
        return pane;
    }
}
