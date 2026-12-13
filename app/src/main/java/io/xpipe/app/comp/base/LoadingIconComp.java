package io.xpipe.app.comp.base;

import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;

import javafx.animation.AnimationTimer;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;

import java.util.function.Consumer;

public class LoadingIconComp extends SimpleRegionBuilder {

    private static final char[] chars = new char[] {'⠋', '⠙', '⠹', '⠸', '⠼', '⠴', '⠦', '⠧', '⠇', '⠏'};

    private final ObservableValue<Boolean> show;
    private final Consumer<Node> fontSize;

    public LoadingIconComp(ObservableValue<Boolean> show, Consumer<Node> fontSize) {
        this.show = show;
        this.fontSize = fontSize;
    }

    @Override
    protected Region createSimple() {
        var label = new Label();
        fontSize.accept(label);
        label.setAlignment(Pos.CENTER);
        label.setText(Character.toString(chars[0]));
        label.getStyleClass().add("loading-icon-comp");

        label.setPrefWidth(16);
        label.setPrefHeight(16);

        var timer = new AnimationTimer() {

            long init = 0;
            int index = 0;

            @Override
            public void handle(long now) {
                if (init == 0) {
                    init = now;
                }

                var nowMs = now;
                if ((nowMs - init) > 250 * 1_000_000L) {
                    label.setText(Character.toString(chars[index]));
                    init = nowMs;
                    index = (index + 1) % chars.length;
                }
            }
        };

        label.setVisible(show.getValue());
        Listeners.attachWithScene(label, show, val -> {
            PlatformThread.runLaterIfNeeded(() -> {
                label.setVisible(val);
                if (val && label.getScene() != null) {
                    timer.start();
                } else {
                    timer.stop();
                }
            });
        });
        // A running AnimationTimer is referenced by the toolkit and would retain the label
        label.sceneProperty().subscribe(scene -> {
            if (scene == null) {
                timer.stop();
            } else if (show.getValue()) {
                // attachWithScene skips its consumer when re-added to the same scene with an unchanged value
                timer.start();
            }
        });

        return label;
    }
}
