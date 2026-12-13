package io.xpipe.app.core.window;

import io.xpipe.app.platform.Listeners;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.SidebarLocation;
import io.xpipe.app.util.NativeMacOsWindowControl;
import io.xpipe.app.util.OsType;

import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.layout.Region;
import javafx.stage.Stage;

import org.apache.commons.lang3.SystemUtils;

// So much work for a just few pixel differences in corner radius ...
public class AppWindowCorners {

    public enum Corner {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_RIGHT,
        BOTTOM_LEFT
    }

    // Null if unknown
    private static final ObjectProperty<Double> baseRadius = new SimpleObjectProperty<>();
    // Maximized and fullscreen windows are not rounded
    private static final BooleanProperty squaredCorners = new SimpleBooleanProperty();
    private static final ObservableValue<Double> effectiveRadius = Bindings.createObjectBinding(
            () -> baseRadius.get() != null && squaredCorners.get() ? 0.0 : baseRadius.get(), baseRadius, squaredCorners);

    private static final double INSET = 5;
    // Content regions are slightly inset from the window edges, e.g. by padding or a scrollbar
    private static final double EDGE_DISTANCE = 15;

    public static ObservableValue<Double> windowRadius() {
        return effectiveRadius;
    }

    public static void update(Stage stage) {
        squaredCorners.bind(stage.maximizedProperty().or(stage.fullScreenProperty()));

        if (baseRadius.get() != null) {
            return;
        }

        Double radius = switch (OsType.ofLocal()) {
            // Depends on the desktop environment and its window decorations, so there is no reliable way to tell
            case OsType.Linux ignored -> null;
            case OsType.MacOs ignored -> {
                var r = new NativeMacOsWindowControl(stage).getCornerRadius();
                yield r.isPresent() ? r.getAsDouble() : null;
            }
            // Windows 11 rounds top-level windows with a fixed radius of 8 pixels
            // Windows 10 windows have square corners
            case OsType.Windows ignored -> SystemUtils.IS_OS_WINDOWS_11 ? 8.0 : 0.0;
        };
        baseRadius.set(radius);
    }

    public static void bind(Region region, ObservableValue<Corner> corner, int normalRadius) {
        var style = Bindings.createStringBinding(
                () -> createStyle(corner.getValue(), normalRadius), effectiveRadius, corner, AppPrefs.get().theme());
        // A bound style property reapplies the CSS of the whole subtree on every invalidation,
        // even if the value is the same, which happens constantly for position-dependent corners.
        // The region also has to keep the binding alive, as its dependencies only reference it weakly
        Listeners.subscribeWithScene(region, style, region::setStyle);
    }

    // For content regions that can reach a bottom window corner, depending on their position and the app sidebar side
    public static void bindBottomCorner(Region region, int normalRadius) {
        var corner = Bindings.createObjectBinding(
                () -> {
                    var scene = region.getScene();
                    if (scene == null) {
                        return null;
                    }

                    var bounds = region.localToScene(region.getBoundsInLocal());
                    if (scene.getHeight() - bounds.getMaxY() > EDGE_DISTANCE) {
                        return null;
                    }

                    var sidebar = AppPrefs.get().sidebarLocation().getValue();
                    if (sidebar == SidebarLocation.RIGHT && bounds.getMinX() < EDGE_DISTANCE) {
                        return Corner.BOTTOM_LEFT;
                    }
                    if (sidebar == SidebarLocation.LEFT && scene.getWidth() - bounds.getMaxX() < EDGE_DISTANCE) {
                        return Corner.BOTTOM_RIGHT;
                    }
                    return null;
                },
                AppPrefs.get().sidebarLocation(),
                region.sceneProperty(),
                region.localToSceneTransformProperty(),
                region.boundsInLocalProperty());
        bind(region, corner, normalRadius);
    }

    private static String createStyle(Corner corner, int normalRadius) {
        var windowRadius = effectiveRadius.getValue();
        if (windowRadius == null || corner == null) {
            return "";
        }

        var theme = AppPrefs.get().theme().getValue();
        var defaultRadius = theme != null && theme.getCssId().equals("nord") ? 0 : normalRadius;
        var cornerRadius = (int) Math.max(defaultRadius, Math.round(windowRadius - INSET));
        var radii = new int[] {defaultRadius, defaultRadius, defaultRadius, defaultRadius};
        radii[corner.ordinal()] = cornerRadius;
        var value = "%d %d %d %d".formatted(radii[0], radii[1], radii[2], radii[3]);
        return "-fx-background-radius: " + value + "; -fx-border-radius: " + value + ";";
    }
}
