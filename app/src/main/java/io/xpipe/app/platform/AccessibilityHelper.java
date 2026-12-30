package io.xpipe.app.platform;

import io.xpipe.app.prefs.AppPrefs;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ObservableMap;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Control;
import javafx.scene.control.Slider;
import javafx.scene.control.TextInputControl;

import atlantafx.base.controls.ToggleSwitch;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class AccessibilityHelper {

    public static boolean isReducedMotion() {
        return Platform.getPreferences().isReducedMotion()
                || (AppPrefs.get() != null && AppPrefs.get().performanceMode().get());
    }

    public static boolean isIncreasedContrast() {
        var prefs = Platform.getPreferences();
        // GNOME switches to the HighContrast theme when high contrast is enabled. There is no preference for it on macOS
        return prefs.getBoolean("Windows.SPI.HighContrast").orElse(false)
                || prefs.getString("GTK.theme_name").orElse("").startsWith("HighContrast");
    }

    // Finds the first control in a comp that has no text of its own, so that has to be named by a label
    public static Control findInput(Node node) {
        return findControl(
                node,
                c -> c instanceof TextInputControl
                        || c instanceof ComboBoxBase<?>
                        || c instanceof Slider
                        || (c instanceof ToggleSwitch t
                                && (t.getText() == null || t.getText().isEmpty())));
    }

    private static Control findControl(Node node, Predicate<Control> filter) {
        if (node instanceof Control c) {
            return filter.test(c) ? c : null;
        }

        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                var found = findControl(child, filter);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
