package io.xpipe.app.comp;

import io.xpipe.app.comp.base.TooltipHelper;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.PlatformThread;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.Region;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class RegionDescriptor {

    ObservableValue<String> name;
    ObservableValue<String> description;
    KeyCombination shortcut;
    FocusTraversal focusTraversal;

    @Builder.Default
    boolean showTooltips = true;

    public enum FocusTraversal {
        DISABLED,
        ENABLED_FOR_ACCESSIBILITY,
        ENABLED
    }

    public void apply(Region r) {
        var accessibleText = getName() != null
                ? Bindings.createStringBinding(
                        () -> {
                            var s = getName().getValue() + "\n\n";
                            if (getShortcut() != null) {
                                s += AppI18n.get("shortcut") + ": "
                                        + getShortcut().getDisplayText();
                            }
                            return s.strip();
                        },
                        AppI18n.activeLanguage(),
                        getName())
                : null;

        if (name != null && showTooltips) {
            var tooltipText = Bindings.createStringBinding(
                    () -> {
                        var s = "";
                        if (getName() != null) {
                            s += getName().getValue() + "\n\n";
                        }
                        if (getDescription() != null) {
                            var desc = getDescription().getValue();
                            if (desc != null) {
                                s += desc + "\n\n";
                            }
                        }
                        if (getShortcut() != null) {
                            s += AppI18n.get("shortcut") + ": " + getShortcut().getDisplayText();
                        }
                        return s.strip();
                    },
                    AppI18n.activeLanguage(),
                    getName() != null ? getName() : new ReadOnlyObjectWrapper<>(),
                    getDescription() != null ? getDescription() : new ReadOnlyObjectWrapper<>());

            var tt = TooltipHelper.create(PlatformThread.sync(tooltipText));
            Tooltip.install(r, tt);
        }

        // The accessible text would be reported instead of the value of these inputs
        var nameAsHelp = accessibleText != null && (r instanceof TextInputControl || r instanceof ComboBoxBase<?>);
        if (nameAsHelp) {
            var help = Bindings.createStringBinding(
                    () -> {
                        var desc = getDescription() != null ? getDescription().getValue() : null;
                        return desc != null ? accessibleText.getValue() + "\n\n" + desc : accessibleText.getValue();
                    },
                    accessibleText,
                    getDescription() != null ? getDescription() : new ReadOnlyObjectWrapper<>());
            r.accessibleHelpProperty().bind(PlatformThread.sync(help));
        } else {
            if (accessibleText != null) {
                r.accessibleTextProperty().bind(PlatformThread.sync(accessibleText));
            }
            if (getDescription() != null) {
                r.accessibleHelpProperty().bind(PlatformThread.sync(getDescription()));
            }
        }
        if (getFocusTraversal() != null) {
            switch (getFocusTraversal()) {
                case DISABLED -> {
                    r.setFocusTraversable(false);
                }
                case ENABLED_FOR_ACCESSIBILITY -> {
                    r.focusTraversableProperty().bind(Platform.accessibilityActiveProperty());
                }
                case ENABLED -> {
                    r.setFocusTraversable(true);
                }
            }
        }
    }

    public static class RegionDescriptorBuilder {

        public RegionDescriptorBuilder nameKey(String key) {
            return name(AppI18n.observable(key));
        }

        public RegionDescriptorBuilder expandName(ObservableValue<Boolean> expanded) {
            return name(Bindings.createStringBinding(
                    () -> AppI18n.get(expanded.getValue() ? "collapse" : "expand"),
                    expanded,
                    AppI18n.activeLanguage()));
        }
    }
}
