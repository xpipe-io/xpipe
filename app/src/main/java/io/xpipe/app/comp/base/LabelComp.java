package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Pos;
import javafx.scene.control.Label;

import lombok.AllArgsConstructor;

@AllArgsConstructor
public class LabelComp extends RegionBuilder<Label> {

    private final ObservableValue<String> text;
    private final ObservableValue<LabelGraphic> graphic;

    public LabelComp(String text, LabelGraphic graphic) {
        this(new ReadOnlyStringWrapper(text), new ReadOnlyObjectWrapper<>(graphic));
    }

    public LabelComp(String text) {
        this(new ReadOnlyStringWrapper(text));
    }

    public LabelComp(ObservableValue<String> text) {
        this(text, new ReadOnlyObjectWrapper<>());
    }

    @Override
    public Label createSimple() {
        var label = new CachedHeightLabel();
        Listeners.subscribeWithScene(label, text, t -> {
            PlatformThread.runLaterIfNeeded(() -> label.setText(t));
        });
        Listeners.subscribeWithScene(label, graphic, t -> {
            PlatformThread.runLaterIfNeeded(() -> label.setGraphic(t != null ? t.createGraphicNode() : null));
        });
        label.setAlignment(Pos.CENTER);
        return label;
    }
}
