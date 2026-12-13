package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.platform.Listeners;

import javafx.application.Platform;
import javafx.beans.property.Property;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;

import java.util.Objects;

public class TextFieldComp extends RegionBuilder<TextField> {

    private final Property<String> value;

    public TextFieldComp(Property<String> value) {
        this.value = value;
    }

    static boolean isSameText(String text, String value) {
        return Objects.equals(text, value) || (value == null && (text == null || text.isEmpty()));
    }

    @Override
    public TextField createSimple() {
        var text = new TextField(value.getValue() != null ? value.getValue() : "");
        text.textProperty().addListener((c, o, n) -> {
            var val = n != null && n.length() > 0 ? n : null;
            if (!Objects.equals(val, value.getValue())) {
                value.setValue(val);
            }
        });
        var value = this.value;
        Listeners.listenWeak(text, value, (t, n) -> {
            if (Platform.isFxApplicationThread() && isSameText(t.getText(), n)) {
                return;
            }

            // Always defer, as this might be called from within a text change of the field itself
            // Modifying the text during that throws exceptions in JavaFX
            Platform.runLater(() -> {
                var current = value.getValue();
                // Check if control value is the same. Then don't set it as that might cause bugs
                if (isSameText(t.getText(), current)) {
                    return;
                }

                t.setText(current);
            });
        });

        text.setOnKeyPressed(ke -> {
            if (ke.getCode().equals(KeyCode.ENTER)) {
                text.getScene().getRoot().requestFocus();
            }
        });

        return text;
    }
}
