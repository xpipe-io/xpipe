package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionStructure;
import io.xpipe.app.comp.RegionStructureBuilder;
import io.xpipe.app.platform.Listeners;

import javafx.application.Platform;
import javafx.beans.property.Property;
import javafx.scene.control.TextArea;
import javafx.scene.layout.AnchorPane;

import lombok.Builder;
import lombok.Value;

import java.util.Objects;

public class TextAreaComp extends RegionStructureBuilder<AnchorPane, TextAreaComp.Structure> {

    private final Property<String> value;

    public TextAreaComp(Property<String> value) {
        this.value = value;
    }

    @Override
    public Structure createBase() {
        var text = new TextArea(value.getValue());
        text.setPrefRowCount(5);
        text.textProperty().addListener((c, o, n) -> {
            var val = n != null && n.length() > 0 ? n : null;
            if (!Objects.equals(val, value.getValue())) {
                value.setValue(val);
            }
        });
        var value = this.value;
        Listeners.listenWeak(text, value, (t, n) -> {
            if (Platform.isFxApplicationThread() && TextFieldComp.isSameText(t.getText(), n)) {
                return;
            }

            Platform.runLater(() -> {
                var current = value.getValue();
                // Check if control value is the same. Then don't set it as that might cause bugs
                if (TextFieldComp.isSameText(t.getText(), current)) {
                    return;
                }

                t.setText(current);
            });
        });

        var anchorPane = new AnchorPane(text);
        AnchorPane.setBottomAnchor(text, 0.0);
        AnchorPane.setTopAnchor(text, 0.0);
        AnchorPane.setLeftAnchor(text, 0.0);
        AnchorPane.setRightAnchor(text, 0.0);

        return new Structure(anchorPane, text);
    }

    @Value
    @Builder
    public static class Structure implements RegionStructure<AnchorPane> {
        AnchorPane pane;
        TextArea textArea;

        @Override
        public AnchorPane get() {
            return pane;
        }
    }
}
