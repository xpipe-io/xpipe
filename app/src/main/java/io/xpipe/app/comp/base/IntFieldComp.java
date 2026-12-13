package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.platform.Listeners;

import javafx.application.Platform;
import javafx.beans.property.Property;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyEvent;

import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;

@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class IntFieldComp extends RegionBuilder<TextField> {

    Property<Integer> value;
    int minValue;
    int maxValue;

    public IntFieldComp(Property<Integer> value) {
        this.value = value;
        this.minValue = 0;
        this.maxValue = Integer.MAX_VALUE;
    }

    @Override
    public TextField createSimple() {
        var field = new TextField(value.getValue() != null ? value.getValue().toString() : null);

        var value = this.value;
        var minValue = this.minValue;
        var maxValue = this.maxValue;
        Listeners.listenWeak(field, value, (f, n) -> {
            if (Platform.isFxApplicationThread()
                    && TextFieldComp.isSameText(f.getText(), n != null ? n.toString() : null)) {
                return;
            }

            Platform.runLater(() -> {
                var newValue = value.getValue();
                // Check if control value is the same. Then don't set it as that might cause bugs
                if (TextFieldComp.isSameText(f.getText(), newValue != null ? newValue.toString() : null)) {
                    return;
                }

                if (newValue == null) {
                    f.setText(null);
                    return;
                }

                if (newValue < minValue) {
                    value.setValue(minValue);
                    return;
                }

                if (newValue > maxValue) {
                    value.setValue(maxValue);
                    return;
                }

                f.setText(newValue.toString());
            });
        });

        field.addEventFilter(KeyEvent.KEY_TYPED, keyEvent -> {
            if (minValue < 0) {
                if (!"-0123456789".contains(keyEvent.getCharacter())) {
                    keyEvent.consume();
                }
            } else {
                if (!"0123456789".contains(keyEvent.getCharacter())) {
                    keyEvent.consume();
                }
            }
        });

        field.textProperty().addListener((observableValue, oldValue, newValue) -> {
            if (newValue == null
                    || newValue.isEmpty()
                    || (minValue < 0 && "-".equals(newValue))
                    || !newValue.matches("-?\\d+")) {
                value.setValue(null);
                return;
            }

            try {
                int intValue = Integer.parseInt(newValue);
                if (intValue > maxValue || (intValue < minValue && intValue < 0)) {
                    Platform.runLater(() -> {
                        field.setText(oldValue);
                    });
                } else if (intValue < minValue) {
                    // This might be a partial input
                } else {
                    value.setValue(intValue);
                }
            } catch (NumberFormatException ignored) {
                // If you really try to break it, you can still insert non-integer text into this
            }
        });

        field.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue || field.getText() == null || !field.getText().matches("-?\\d+")) {
                return;
            }

            try {
                if (Integer.parseInt(field.getText()) < minValue) {
                    field.setText(String.valueOf(minValue));
                }
            } catch (NumberFormatException ignored) {
            }
        });

        return field;
    }
}
