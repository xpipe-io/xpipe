package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.value.ObservableValue;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import atlantafx.base.controls.ToggleSwitch;
import lombok.EqualsAndHashCode;
import lombok.Value;

@Value
@EqualsAndHashCode(callSuper = true)
public class ToggleSwitchComp extends RegionBuilder<ToggleSwitch> {

    Property<Boolean> selected;
    ObservableValue<String> name;
    ObservableValue<LabelGraphic> graphic;

    @Override
    public ToggleSwitch createSimple() {
        var s = new ToggleSwitch();
        s.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.SPACE || event.getCode() == KeyCode.ENTER) {
                s.setSelected(!s.isSelected());
                event.consume();
            }
        });
        s.accessibleTextProperty()
                .bind(Bindings.createStringBinding(
                        () -> {
                            if (name != null && name.getValue() != null) {
                                return name.getValue();
                            }

                            return AppI18n.get("toggleButton");
                        },
                        name != null ? name : new ReadOnlyObjectWrapper<>(),
                        AppI18n.activeLanguage()));
        s.setAlignment(Pos.CENTER);
        s.getStyleClass().add("toggle-switch-comp");
        s.setSelected(selected.getValue() != null ? selected.getValue() : false);
        s.selectedProperty().addListener((observable, oldValue, newValue) -> {
            selected.setValue(newValue);
        });
        Listeners.attachWithScene(s, selected, newValue -> {
            PlatformThread.runLaterIfNeeded(() -> {
                s.setSelected(newValue != null ? newValue : false);
            });
        });
        if (name != null) {
            Listeners.subscribeWithScene(s, name, value -> {
                PlatformThread.runLaterIfNeeded(() -> {
                    s.setText(value);
                });
            });
        }
        if (graphic != null) {
            Listeners.subscribeWithScene(s, graphic, value -> {
                PlatformThread.runLaterIfNeeded(() -> {
                    s.setGraphic(value != null ? value.createGraphicNode() : null);
                });
            });
            s.setAlignment(Pos.CENTER);
            s.pseudoClassStateChanged(PseudoClass.getPseudoClass("has-graphic"), true);
            // Small switch with a large graphic label
            AppFontSizes.xs(s);
            s.skinProperty().subscribe(skin -> {
                var label = skin != null ? s.lookup(".label") : null;
                if (label != null) {
                    AppFontSizes.xxxl(label);
                }
            });
        }
        return s;
    }
}
