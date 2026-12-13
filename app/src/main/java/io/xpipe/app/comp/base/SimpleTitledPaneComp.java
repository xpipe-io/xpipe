package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.platform.LabelGraphic;

import javafx.beans.value.ObservableValue;
import javafx.scene.control.TitledPane;

public class SimpleTitledPaneComp extends RegionBuilder<TitledPane> {

    private final ObservableValue<String> name;
    private final BaseRegionBuilder<?, ?> content;
    private final boolean collapsible;
    private final LabelGraphic icon;

    public SimpleTitledPaneComp(ObservableValue<String> name, BaseRegionBuilder<?, ?> content, boolean collapsible) {
        this(name, content, collapsible, null);
    }

    public SimpleTitledPaneComp(
            ObservableValue<String> name, BaseRegionBuilder<?, ?> content, boolean collapsible, LabelGraphic icon) {
        this.name = name;
        this.content = content;
        this.collapsible = collapsible;
        this.icon = icon;
    }

    @Override
    public TitledPane createSimple() {
        var r = content.build();
        r.getStyleClass().add("content");
        var tp = new TitledPane(null, r);
        tp.textProperty().bind(name);
        tp.getStyleClass().add("simple-titled-pane-comp");
        tp.setExpanded(true);
        tp.setCollapsible(collapsible);
        if (icon != null) {
            tp.setGraphic(new IconTileComp(icon).build());
            tp.setGraphicTextGap(4);
        }
        return tp;
    }
}
