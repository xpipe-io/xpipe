package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionStructure;
import io.xpipe.app.comp.RegionStructureBuilder;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.util.OsType;

import javafx.application.Platform;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;

import lombok.Builder;
import lombok.Value;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public class LazyTextFieldComp extends RegionStructureBuilder<StackPane, LazyTextFieldComp.Structure> {

    private final Property<String> currentValue;
    private final Property<String> appliedValue;

    public LazyTextFieldComp(Property<String> appliedValue) {
        this.appliedValue = appliedValue;
        this.currentValue = new SimpleStringProperty(appliedValue.getValue());
    }

    @Override
    public Structure createBase() {
        // Handles external updates
        appliedValue.addListener((observable, oldValue, n) -> {
            PlatformThread.runLaterIfNeeded(() -> {
                currentValue.setValue(n);
            });
        });

        // Shows the value until the text field is created
        var label = new Label();
        label.setMinWidth(50);
        label.maxWidthProperty().bind(label.prefWidthProperty());
        label.textProperty().bind(currentValue);
        label.getStyleClass().add("lazy-text-field-label");
        // A text field shifts its text by half of the caret width, the label should show it at the same position
        label.setTranslateX(0.5);

        var stack = new StackPane();
        stack.getChildren().add(label);
        stack.setAlignment(Pos.CENTER_LEFT);
        stack.prefWidthProperty().bind(label.prefWidthProperty());

        var textField = new AtomicReference<TextField>();
        Supplier<TextField> textFieldSupplier = () -> {
            if (textField.get() == null) {
                var r = createTextField();
                textField.set(r);
                label.setVisible(false);
                label.paddingProperty().bind(r.paddingProperty());
                stack.getChildren().add(r);
                stack.prefHeightProperty().bind(r.heightProperty());
            }
            return textField.get();
        };

        stack.focusedProperty().addListener((observable, oldValue, n) -> {
            if (n) {
                var r = textFieldSupplier.get();
                r.setDisable(false);
                r.requestFocus();
            }
        });

        var structure = new Structure(stack, label, textFieldSupplier);
        // Allows the structure to be used as a weak reference owner
        BindingsHelper.preserve(stack, structure);
        return structure;
    }

    private TextField createTextField() {
        var r = new TextField();

        r.setOnKeyPressed(ke -> {
            if (ke.getCode().equals(KeyCode.ESCAPE)) {
                currentValue.setValue(appliedValue.getValue());
            }

            if (ke.getCode().equals(KeyCode.ENTER) || ke.getCode().equals(KeyCode.ESCAPE)) {
                r.getParent().getParent().requestFocus();
            }

            ke.consume();
        });

        r.focusedProperty().addListener((c, o, n) -> {
            if (n && OsType.ofLocal() != OsType.WINDOWS) {
                Platform.runLater(() -> {
                    r.selectEnd();
                });
            }

            if (!n) {
                appliedValue.setValue(currentValue.getValue());
                r.setDisable(true);
            }
        });

        r.setMinWidth(0);
        r.setDisable(true);
        r.prefWidthProperty().bind(r.minWidthProperty());

        r.setText(currentValue.getValue());
        currentValue.addListener((observable, oldValue, n) -> {
            if (Platform.isFxApplicationThread() && TextFieldComp.isSameText(r.getText(), n)) {
                return;
            }

            Platform.runLater(() -> {
                var current = currentValue.getValue();
                // Check if control value is the same. Then don't set it as that might cause bugs
                if (TextFieldComp.isSameText(r.getText(), current)) {
                    return;
                }

                r.setText(current);
            });
        });
        r.textProperty().addListener((observable, oldValue, newValue) -> {
            currentValue.setValue(newValue != null && newValue.length() > 0 ? newValue : null);
        });

        r.getStyleClass().add("lazy-text-field-comp");
        return r;
    }

    @Value
    @Builder
    public static class Structure implements RegionStructure<StackPane> {
        StackPane pane;
        Label label;
        Supplier<TextField> textFieldSupplier;

        // The text field is only created once it is requested, as most values are never edited
        public TextField getTextField() {
            return textFieldSupplier.get();
        }

        @Override
        public StackPane get() {
            return pane;
        }
    }
}
