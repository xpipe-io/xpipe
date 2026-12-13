package io.xpipe.app.core.window;

import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.platform.PlatformInit;
import io.xpipe.app.util.RemoteDesktopWindow;

import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class AppSideWindow {

    public static Optional<ButtonType> showBlockingAlert(Consumer<Alert> c) {
        PlatformInit.init(true);

        Supplier<Alert> supplier = () -> {
            Alert a = createEmptyAlert();
            var s = (Stage) a.getDialogPane().getScene().getWindow();
            AppWindowBounds.fixInvalidStagePosition(s);
            AppWindowStyle.addFontSize(s.getScene());
            a.getDialogPane().getScene().addEventHandler(KeyEvent.KEY_PRESSED, event -> {
                if (new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN).match(event)) {
                    s.close();
                    event.consume();
                    return;
                }

                if (event.getCode().equals(KeyCode.ESCAPE)) {
                    s.close();
                    event.consume();
                }
            });
            return a;
        };

        AtomicReference<Optional<ButtonType>> result = new AtomicReference<>();
        if (!Platform.isFxApplicationThread()) {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.runLater(() -> {
                try {
                    Alert a = supplier.get();
                    c.accept(a);
                    result.set(a.showAndWait());
                } catch (Throwable t) {
                    result.set(Optional.empty());
                } finally {
                    latch.countDown();
                }
            });
            try {
                latch.await();
            } catch (InterruptedException ignored) {
            }
        } else {
            Alert a = supplier.get();
            c.accept(a);
            result.set(a.showAndWait());
        }
        return result.get();
    }

    public static Alert createEmptyAlert() {
        Alert alert = new Alert(Alert.AlertType.NONE);
        alert.initModality(Modality.NONE);
        if (AppMainWindow.get() != null
                && AppMainWindow.get().getStage().isShowing()
                && !AppMainWindow.get().getStage().isIconified()
                && (RemoteDesktopWindow.get().getStage() == null
                        || !RemoteDesktopWindow.get().getStage().isShowing())) {
            alert.initOwner(AppMainWindow.get().getStage());
        }
        AppWindowStyle.setSceneFill(alert.getDialogPane().getScene());
        var stage = (Stage) alert.getDialogPane().getScene().getWindow();
        AppModifiedStage.prepareStage(stage);
        AppWindowStyle.addIcons(stage);
        AppWindowStyle.addStylesheets(alert.getDialogPane().getScene());
        AppWindowStyle.addNavigationPseudoClasses(alert.getDialogPane().getScene());
        // The header and buttons are only created once the content is configured
        stage.addEventHandler(WindowEvent.WINDOW_SHOWING, e -> {
            var pane = alert.getDialogPane();
            pane.lookupAll(".button").forEach(AppFontSizes::xs);
            var header = pane.lookup(".header-panel");
            if (header != null) {
                AppFontSizes.xxl(header);
                pane.getChildren().stream()
                        .filter(node -> node instanceof Label && node.getStyleClass().contains("content"))
                        .forEach(AppFontSizes::xs);
            }
        });
        return alert;
    }
}
