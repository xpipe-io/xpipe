package io.xpipe.app.core.window;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.KdeWindowColors;
import io.xpipe.app.util.NativeMacOsWindowControl;
import io.xpipe.app.util.NativeWinWindowControl;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.RemoteDesktopWindow;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.css.PseudoClass;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;
import javafx.util.Duration;

import lombok.SneakyThrows;
import org.apache.commons.lang3.SystemUtils;

import java.util.Optional;


public class AppModifiedStage extends Stage {

    public static boolean mergeFrame() {
        return SystemUtils.IS_OS_WINDOWS_10 || SystemUtils.IS_OS_WINDOWS_11 || SystemUtils.IS_OS_MAC;
    }

    public static void init() {
        ObservableList<Window> list = Window.getWindows();
        list.addListener((ListChangeListener<Window>) c -> {
            if (c.next() && c.wasAdded()) {
                var added = c.getAddedSubList();
                for (Window window : added) {
                    if (window instanceof Stage stage) {
                        hookUpStage(stage);
                    }
                }
            }
        });
    }

    public static void prepareStage(Stage stage) {
        if (mergeFrame()) {
            stage.initStyle(StageStyle.UNIFIED);
        }
    }

    private static void hookUpStage(Stage stage) {
        applyModes(stage);

        // A stage is added to the window list again every time it is shown
        // The listeners only have to be added once though
        if (stage.getProperties().putIfAbsent("appModifiedStageHookedUp", true) != null) {
            return;
        }

        if (AppPrefs.get() != null) {
            Listeners.listenWeak(stage, AppPrefs.get().theme(), (s, v) -> updateStage(s));
            Listeners.listenWeak(stage, AppPrefs.get().performanceMode(), (s, v) -> updateStage(s));
        }
        if (stage.getScene() != null) {
            Listeners.listenWeak(stage, stage.getScene().rootProperty(), (s, v) -> applyModes(s));
        }
        if (OsType.ofLocal() == OsType.LINUX && AppSystemInfo.ofLinux().isKde()) {
            Listeners.listenWeak(stage, stage.focusedProperty(), (s, v) -> applyModes(s));
        }
    }

    @SneakyThrows
    private static void applyModes(Stage stage) {
        if (AppOperationMode.isInShutdown()) {
            return;
        }

        if (stage.getScene() == null) {
            return;
        }

        if (!stage.isShowing()) {
            return;
        }

        if (AppPrefs.get() == null || AppPrefs.get().theme().getValue() == null) {
            setSeamlessFrame(stage, false);
            return;
        }

        try {
            switch (OsType.ofLocal()) {
                case OsType.Linux ignored -> {
                    var scene = stage.getScene();
                    var dark = AppPrefs.get().theme().getValue().isDark();
                    var isMainWindow = AppMainWindow.get() != null && AppMainWindow.get().getStage() == stage;
                    var useSystemColors = isMainWindow
                            && AppSystemInfo.ofLinux().isKde()
                            && !AppPrefs.get().performanceMode().get();
                    var color = useSystemColors
                            ? KdeWindowColors.read()
                                    .flatMap(c -> c.getTitleBar(dark, stage.isFocused()))
                                    .orElse(null)
                            : null;
                    // The frame areas are transparent for a seamless frame and show the scene fill
                    if (color != null) {
                        scene.fillProperty().unbind();
                        scene.setFill(color);
                    } else if (isMainWindow && !scene.fillProperty().isBound()) {
                        AppWindowStyle.setSceneFill(scene);
                    }
                    setSeamlessFrame(stage, color != null);
                }
                case OsType.MacOs ignored -> {
                    var ctrl = new NativeMacOsWindowControl(stage);
                    var seamlessFrame = AppMainWindow.get() != null
                            && AppMainWindow.get().getStage() == stage
                            && !AppPrefs.get().performanceMode().get()
                            && mergeFrame();
                    var seamlessFrameApplied = ctrl.setAppearance(
                                    seamlessFrame,
                                    AppPrefs.get().theme().getValue().isDark())
                            && seamlessFrame;
                    setSeamlessFrame(stage, seamlessFrameApplied);
                }
                case OsType.Windows ignored -> {
                    var ctrl = new NativeWinWindowControl(stage);
                    ctrl.setWindowAttribute(
                            NativeWinWindowControl.DmwaWindowAttribute.DWMWA_USE_IMMERSIVE_DARK_MODE.get(),
                            AppPrefs.get().theme().getValue().isDark());
                    boolean seamlessFrame;
                    if (AppPrefs.get().performanceMode().get()
                            || !mergeFrame()
                            || AppMainWindow.get() == null
                            || (stage != AppMainWindow.get().getStage()
                                    && stage != RemoteDesktopWindow.get().getStage())) {
                        seamlessFrame = false;
                        // The backdrop might have been applied before, e.g. prior to enabling the performance mode
                        ctrl.setWindowBackdrop(NativeWinWindowControl.DwmSystemBackDropType.NONE);
                    } else {
                        // This is not available on Windows 10
                        seamlessFrame = ctrl.setWindowBackdrop(NativeWinWindowControl.DwmSystemBackDropType.MICA)
                                || SystemUtils.IS_OS_WINDOWS_10;
                    }
                    setSeamlessFrame(stage, seamlessFrame);
                }
            }
        } catch (Throwable t) {
            ErrorEventFactory.fromThrowable(t).omit().handle();
        }
    }

    private static void setSeamlessFrame(Stage stage, boolean seamless) {
        var root = stage.getScene().getRoot();
        root.pseudoClassStateChanged(PseudoClass.getPseudoClass("seamless-frame"), seamless);
        root.pseudoClassStateChanged(PseudoClass.getPseudoClass("separate-frame"), !seamless);
    }

    private static void updateStage(Stage stage) {
        if (!stage.isShowing()) {
            return;
        }

        PlatformThread.runLaterIfNeeded(() -> {
            var transition = new PauseTransition(Duration.millis(300));
            transition.setOnFinished(e -> {
                applyModes(stage);
                // We only need to update the frame by resizing on Windows
                if (OsType.ofLocal() == OsType.WINDOWS) {
                    stage.setWidth(stage.getWidth() - 1);
                    Platform.runLater(() -> {
                        stage.setWidth(stage.getWidth() + 1);
                    });
                }
            });
            transition.play();
        });
    }
}
