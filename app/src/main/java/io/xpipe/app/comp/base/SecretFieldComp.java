package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.RegionStructure;
import io.xpipe.app.comp.RegionStructureBuilder;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.ClipboardHelper;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.secret.InPlaceSecretValue;

import javafx.application.Platform;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.scene.AccessibleAttribute;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import atlantafx.base.controls.Popover;
import atlantafx.base.layout.InputGroup;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.ArrayList;
import java.util.List;

public class SecretFieldComp extends RegionStructureBuilder<InputGroup, SecretFieldComp.Structure> {

    private final ObjectProperty<InPlaceSecretValue> value;
    private final boolean allowCopy;
    private final List<BaseRegionBuilder<?, ?>> additionalButtons = new ArrayList<>();

    public SecretFieldComp(ObjectProperty<InPlaceSecretValue> value, boolean allowCopy) {
        this.value = value;
        this.allowCopy = allowCopy;
    }

    public static SecretFieldComp ofString(Property<String> s) {
        var prop = new SimpleObjectProperty<>(s.getValue() != null ? InPlaceSecretValue.of(s.getValue()) : null);
        prop.addListener((observable, oldValue, newValue) -> {
            s.setValue(newValue != null ? new String(newValue.getSecret()) : null);
        });
        s.addListener((observableValue, s1, t1) -> {
            prop.set(t1 != null ? InPlaceSecretValue.of(t1) : null);
        });
        return new SecretFieldComp(prop, false);
    }

    public void addButton(BaseRegionBuilder<?, ?> button) {
        this.additionalButtons.add(button);
    }

    protected InPlaceSecretValue encrypt(char[] c) {
        return InPlaceSecretValue.of(c);
    }

    @Override
    public Structure createBase() {
        var copyButton = new ButtonComp(null, new FontIcon("mdi2c-clipboard-multiple-outline"), () -> {
                    ClipboardHelper.copyPassword(value.getValue(), true);
                })
                .disable(value.isNull())
                .describe(d -> d.nameKey("copy"));

        var list = new ArrayList<BaseRegionBuilder<?, ?>>();
        var fieldComp = RegionBuilder.of(() -> createField());
        list.add(fieldComp);
        if (allowCopy) {
            list.add(copyButton);
        }
        list.addAll(additionalButtons);

        var ig = new InputGroupComp(list);
        ig.setMainReference(fieldComp);
        ig.style("secret-field-comp");
        ig.apply(struc -> {
            var field = struc.getChildren().getFirst();
            struc.focusedProperty().addListener((c, o, n) -> {
                if (n) {
                    field.requestFocus();
                }
            });
        });

        var built = ig.build();
        return new Structure(built, (TextField) built.getChildren().getFirst());
    }

    private PasswordField createField() {
        var capsPopover = new Popover();
        var label = new Label();
        label.textProperty().bind(AppI18n.observable("capslockWarning"));
        label.setGraphic(new FontIcon("mdi2i-information-outline"));
        label.setPadding(new Insets(0, 10, 0, 10));
        capsPopover.setContentNode(label);
        capsPopover.setArrowLocation(Popover.ArrowLocation.BOTTOM_CENTER);
        capsPopover.setDetachable(false);

        var field = new SecretPasswordField(capsPopover);
        field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isControlDown() && e.getCode() == KeyCode.BACK_SPACE) {
                var sel = field.getSelection();
                if (sel.getEnd() > 0) {
                    field.setText(field.getText().substring(sel.getEnd()));
                    e.consume();
                }
            }
        });
        field.setText(value.getValue() != null ? value.getValue().getSecretValue() : null);
        field.textProperty().addListener((c, o, n) -> {
            value.setValue(n != null && n.length() > 0 ? encrypt(n.toCharArray()) : null);
        });

        var value = this.value;
        Listeners.listenWeak(field, value, (f, changed) -> {
            if (Platform.isFxApplicationThread()
                    && TextFieldComp.isSameText(f.getText(), changed != null ? changed.getSecretValue() : null)) {
                f.updateCapsPopover();
                return;
            }

            Platform.runLater(() -> {
                var n = value.getValue();
                // Check if control value is the same. Then don't set it as that might cause bugs
                if (!TextFieldComp.isSameText(f.getText(), n != null ? n.getSecretValue() : null)) {
                    f.setText(n != null ? n.getSecretValue() : null);
                }
                f.updateCapsPopover();
            });
        });
        HBox.setHgrow(field, Priority.ALWAYS);
        return field;
    }

    // The value listener reaches the popover through the field, as the popover references the field once shown
    private static class SecretPasswordField extends PasswordField {

        private final Popover capsPopover;

        private SecretPasswordField(Popover capsPopover) {
            this.capsPopover = capsPopover;
        }

        private void updateCapsPopover() {
            var capslock = Platform.isKeyLocked(KeyCode.CAPS);
            if (!capslock.orElse(false)) {
                capsPopover.hide();
                return;
            }
            if (!capsPopover.isShowing() && getScene() != null) {
                capsPopover.show(this);
            }
        }

        @Override
        public Object queryAccessibleAttribute(AccessibleAttribute attribute, Object... parameters) {
            switch (attribute) {
                case TEXT:
                    return getAccessibleText();
                default:
                    return super.queryAccessibleAttribute(attribute, parameters);
            }
        }
    }

    @AllArgsConstructor
    public static class Structure implements RegionStructure<InputGroup> {

        private final InputGroup inputGroup;

        @Getter
        private final TextField field;

        @Override
        public InputGroup get() {
            return inputGroup;
        }
    }
}
