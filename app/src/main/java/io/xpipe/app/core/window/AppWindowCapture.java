package io.xpipe.app.core.window;

import io.xpipe.app.core.AppImages;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;

import javafx.beans.binding.Bindings;
import javafx.collections.ListChangeListener;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.paint.Color;
import javafx.scene.transform.Transform;
import javafx.stage.PopupWindow;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.awt.image.BufferedImage;
import java.io.IOException;
import javax.imageio.ImageIO;

public class AppWindowCapture {

    private static boolean listening;

    public static void init(Stage mainStage) {
        if (AppProperties.get().getContentWidth() == null) {
            return;
        }

        hookUpWindow(mainStage);
        if (listening) {
            return;
        }

        listening = true;
        Window.getWindows().addListener((ListChangeListener<Window>) c -> {
            while (c.next()) {
                if (c.wasAdded()) {
                    c.getAddedSubList().forEach(AppWindowCapture::hookUpWindow);
                }
            }
        });
    }

    private static void hookUpWindow(Window window) {
        var renderScale = AppProperties.get().getRenderScale();
        if (renderScale != null && !window.renderScaleXProperty().isBound()) {
            // The rendered output is scaled to the actual screen scale, but layout snapping uses the render scale
            window.renderScaleXProperty().bind(Bindings.createDoubleBinding(() -> renderScale));
            window.renderScaleYProperty().bind(Bindings.createDoubleBinding(() -> renderScale));
        }

        var scene = window.getScene();
        if (scene == null || scene.getProperties().putIfAbsent("screenshotHandler", true) != null) {
            return;
        }

        // Key events are redirected to open popups first, so the popups need the handler as well
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.F12 && AppMainWindow.get() != null) {
                capture(AppMainWindow.get().getStage());
                event.consume();
            }
        });
    }

    private static void capture(Stage stage) {
        var scene = stage.getScene();
        var scaleX = stage.getRenderScaleX();
        var scaleY = stage.getRenderScaleY();
        var image = snapshot(scene, scaleX, scaleY);
        var originX = stage.getX() + scene.getX();
        var originY = stage.getY() + scene.getY();

        // The window list is in showing order, which matches the stacking order of popups
        var graphics = image.createGraphics();
        for (Window window : Window.getWindows()) {
            if (!window.isShowing() || window.getScene() == null || !isOwnedBy(window, stage)) {
                continue;
            }

            var popupScene = window.getScene();
            var popupImage = snapshot(popupScene, scaleX, scaleY);
            var x = (int) Math.round((window.getX() + popupScene.getX() - originX) * scaleX);
            var y = (int) Math.round((window.getY() + popupScene.getY() - originY) * scaleY);
            graphics.drawImage(popupImage, x, y, null);
        }
        graphics.dispose();

        var file = AppSystemInfo.ofCurrent()
                .getUserHome()
                .resolve("Desktop", AppNames.ofCurrent().getKebapName() + "-screenshot.png");
        try {
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
        TrackEvent.debug("Screenshot taken");
    }

    private static boolean isOwnedBy(Window window, Window owner) {
        while (window instanceof PopupWindow popup) {
            window = popup.getOwnerWindow();
            if (window == owner) {
                return true;
            }
        }
        return false;
    }

    // Scene snapshots are always rendered at a scale of 1
    private static BufferedImage snapshot(Scene scene, double scaleX, double scaleY) {
        var params = new SnapshotParameters();
        params.setFill(scene.getFill() != null ? scene.getFill() : Color.TRANSPARENT);
        params.setTransform(Transform.scale(scaleX, scaleY));
        params.setViewport(new Rectangle2D(0, 0, scene.getWidth() * scaleX, scene.getHeight() * scaleY));
        return AppImages.toAwtImage(scene.getRoot().snapshot(params, null));
    }
}
