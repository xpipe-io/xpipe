package io.xpipe.app.core.window;

import io.xpipe.app.comp.base.AppLayoutComp;
import io.xpipe.app.platform.GlobalObjectProperty;
import io.xpipe.app.comp.base.AppMainWindowContentComp;
import io.xpipe.app.core.*;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageSyncHandler;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.NativeWinWindowControl;
import io.xpipe.app.util.OsType;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.transform.Transform;
import javafx.stage.Screen;
import javafx.stage.Stage;

import lombok.Builder;
import lombok.Getter;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import javax.imageio.ImageIO;

public class AppMainWindow {

    @Getter
    private static final Property<AppLayoutComp.Structure> loadedContent = new SimpleObjectProperty<>();

    @Getter
    // Changed by startup threads while the window content is created
    private static final Property<String> loadingText = new GlobalObjectProperty<>();

    private static AppMainWindow INSTANCE;

    @Getter
    private final Stage stage;

    private final BooleanProperty windowActive = new SimpleBooleanProperty(false);
    private volatile Instant lastUpdate;
    private boolean contentSizeApplied;

    private AppMainWindow(Stage stage) {
        this.stage = stage;
    }

    public static void init(boolean show) {
        if (INSTANCE != null
                && INSTANCE.getStage() != null
                && (!show || INSTANCE.getStage().isShowing())) {
            return;
        }

        PlatformThread.runLaterIfNeededBlocking(() -> {
            initEmpty(show);
        });
    }

    public static void postInit() {
        if (INSTANCE == null || INSTANCE.getStage() == null) {
            return;
        }

        // Ugly solution to only start tracking kb input after we are finished starting up
        // Otherwise, any typed vault password will always make it think that kb input is active
        Platform.runLater(() -> {
            AppWindowStyle.addNavigationPseudoClasses(INSTANCE.getStage().getScene());
        });
    }

    private static synchronized void initEmpty(boolean show) {
        if (INSTANCE != null) {
            if (show) {
                INSTANCE.show();
            }
            return;
        }

        // We could have failed to init
        var app = App.getApp();
        if (app == null) {
            return;
        }

        var stage = app.getStage();
        stage.setMinWidth(300);
        stage.setMinHeight(300);
        INSTANCE = new AppMainWindow(stage);
        AppModifiedStage.prepareStage(stage);

        var content = new AppMainWindowContentComp(stage).build();
        var performanceMode = AppPrefs.get() != null ? AppPrefs.get().performanceMode() : new SimpleBooleanProperty();
        content.opacityProperty()
                .bind(Bindings.createDoubleBinding(
                        () -> {
                            if (OsType.ofLocal() != OsType.MACOS) {
                                return 1.0;
                            }
                            // A translucent root is rendered to an offscreen buffer first
                            if (performanceMode.get()) {
                                return 1.0;
                            }
                            return stage.isFocused() ? 1.0 : 0.8;
                        },
                        stage.focusedProperty(),
                        performanceMode));
        var scene = new Scene(content, -1, -1, false);
        content.prefWidthProperty().bind(scene.widthProperty());
        content.prefHeightProperty().bind(scene.heightProperty());
        AppWindowStyle.setSceneFill(scene);
        AppWindowStyle.setSidebarLocationPseudoClass(scene);

        stage.setScene(scene);
        AppWindowCapture.init(stage);
        if (AppPrefs.get() != null) {
            stage.opacityProperty().bind(PlatformThread.sync(AppPrefs.get().windowOpacity()));
        }
        AppWindowStyle.addIcons(stage);
        AppWindowStyle.addStylesheets(stage.getScene());
        AppWindowStyle.addClickShield(stage);
        AppWindowStyle.addFontSize(scene);
        AppThemeHandler.initThemeHandlers(stage);

        AppWindowTitle.getTitle().subscribe(s -> {
            PlatformThread.runLaterIfNeeded(() -> {
                stage.setTitle(s);
            });
        });

        var state = INSTANCE.loadState();
        TrackEvent.withDebug("Window state loaded").tag("state", state).handle();
        INSTANCE.initializeWindow(state);
        INSTANCE.setupListeners();
        INSTANCE.windowActive.set(true);

        if (show) {
            INSTANCE.show();
        }
    }

    public static void loadingText(String key) {
        loadingText.setValue(key != null && AppI18n.get() != null ? AppI18n.get(key) : "?");
    }

    public static synchronized void initContent() {
        PlatformThread.runLaterIfNeededBlocking(() -> {
            try {
                TrackEvent.info("Window content node creation started");
                var content = new AppLayoutComp();
                var s = content.createBase();
                TrackEvent.info("Window content node structure created");
                loadedContent.setValue(s);
            } catch (Throwable t) {
                ErrorEventFactory.fromThrowable(t).term().handle();
            }
        });
    }

    public static synchronized void resetContent() {
        PlatformThread.runLaterIfNeededBlocking(() -> {
            loadingText.setValue(AppI18n.get(
                    DataStorage.get() != null
                                    && DataStorageSyncHandler.getInstance().supportsSync()
                            ? "synchronizingChanges"
                            : "savingChanges"));
            loadedContent.setValue(null);
        });
    }

    public static synchronized void reset() {
        if (INSTANCE == null) {
            return;
        }

        var stage = INSTANCE.stage;
        PlatformThread.runLaterIfNeededBlocking(() -> stage.setScene(null));
        INSTANCE = null;
    }

    public static AppMainWindow get() {
        return INSTANCE;
    }

    public synchronized void show() {
        stage.show();
        AppWindowCorners.update(stage);
        applyContentSize();

        if (OsType.ofLocal() == OsType.WINDOWS) {
            var currentControl = new NativeWinWindowControl(stage);

            // Clean up old window as the HWND might not be reused
            var oldControl = NativeWinWindowControl.MAIN_WINDOW;
            if (oldControl != null && !oldControl.getWindowHandle().equals(currentControl.getWindowHandle())) {
                AppWindowsLock.unregisterHook(oldControl.getWindowHandle());
                AppWindowsShutdown.unregisterHook();
                NativeWinWindowControl.MAIN_WINDOW = null;
            }

            if (NativeWinWindowControl.MAIN_WINDOW == null) {
                var ctrl = new NativeWinWindowControl(stage);
                NativeWinWindowControl.MAIN_WINDOW = ctrl;
                AppWindowsLock.registerHook(ctrl.getWindowHandle());
                AppWindowsShutdown.registerHook(ctrl.getWindowHandle());
            }
        }
    }

    // The decoration size is only known once the stage is showing
    private void applyContentSize() {
        var width = AppProperties.get().getContentWidth();
        var height = AppProperties.get().getContentHeight();
        if (width == null || height == null || contentSizeApplied) {
            return;
        }

        contentSizeApplied = true;
        var scene = stage.getScene();
        resizeToContent(width, height);

        // On Linux, the decoration size is reported asynchronously after showing, which shrinks the content.
        // A content size change while the window size stays the same means that the decoration size changed
        var appliedWidth = new SimpleDoubleProperty(stage.getWidth());
        var appliedHeight = new SimpleDoubleProperty(stage.getHeight());
        InvalidationListener listener = obs -> {
            if (stage.getWidth() != appliedWidth.get() || stage.getHeight() != appliedHeight.get()) {
                return;
            }

            if (scene.getWidth() == width && scene.getHeight() == height) {
                return;
            }

            resizeToContent(width, height);
            appliedWidth.set(stage.getWidth());
            appliedHeight.set(stage.getHeight());
        };
        scene.widthProperty().addListener(listener);
        scene.heightProperty().addListener(listener);
    }

    private void resizeToContent(int width, int height) {
        var scene = stage.getScene();
        stage.setWidth(width + stage.getWidth() - scene.getWidth());
        stage.setHeight(height + stage.getHeight() - scene.getHeight());
        // Center the content instead of the window to allow for fixed screen recording areas
        var bounds = Screen.getPrimary().getBounds();
        stage.setX(bounds.getMinX() + (bounds.getWidth() - width) / 2 - scene.getX());
        stage.setY(bounds.getMinY() + (bounds.getHeight() - height) / 2 - scene.getY());
    }

    public void hide() {
        PlatformThread.runLaterIfNeeded(() -> {
            if (!stage.isShowing()) {
                return;
            }

            stage.hide();
        });
    }

    public void focus() {
        if (AppPrefs.get() != null
                && !AppPrefs.get().focusWindowOnNotifications().get()) {
            return;
        }

        PlatformThread.runLaterIfNeeded(() -> {
            if (!stage.isShowing()) {
                return;
            }

            stage.setIconified(false);
            stage.requestFocus();
        });
    }

    private synchronized void onChange() {
        var timestamp = Instant.now();
        lastUpdate = timestamp;
        // Reduce printed window updates
        GlobalTimer.delay(
                () -> {
                    if (!timestamp.equals(lastUpdate)) {
                        return;
                    }

                    synchronized (AppMainWindow.this) {
                        logChange();
                    }
                },
                Duration.ofSeconds(1));
    }

    private void logChange() {
        TrackEvent.withDebug("Window resize")
                .tag("x", stage.getX())
                .tag("y", stage.getY())
                .tag("width", stage.getWidth())
                .tag("height", stage.getHeight())
                .tag("maximized", stage.isMaximized())
                .build()
                .handle();
    }

    private void initializeWindow(WindowState state) {
        applyState(state);

        TrackEvent.withDebug("Window initialized")
                .tag("x", stage.getX())
                .tag("y", stage.getY())
                .tag("width", stage.getWidth())
                .tag("height", stage.getHeight())
                .tag("maximized", stage.isMaximized())
                .build()
                .handle();
    }

    private void setupListeners() {
        AppWindowBounds.fixInvalidStagePosition(stage);
        stage.xProperty().addListener((c, o, n) -> {
            if (windowActive.get()) {
                onChange();
            }
        });
        stage.yProperty().addListener((c, o, n) -> {
            if (windowActive.get()) {
                onChange();
            }
        });
        stage.widthProperty().addListener((c, o, n) -> {
            if (windowActive.get()) {
                onChange();
            }
        });
        stage.heightProperty().addListener((c, o, n) -> {
            if (windowActive.get()) {
                onChange();
            }
        });
        stage.maximizedProperty().addListener((c, o, n) -> {
            if (windowActive.get()) {
                onChange();
            }
        });

        stage.setOnHiding(e -> {
            saveState();
        });

        stage.setOnHidden(e -> {
            windowActive.set(false);
        });

        stage.setOnCloseRequest(e -> {
            e.consume();
            AppOperationMode.onWindowClose();
        });

        stage.addEventHandler(KeyEvent.KEY_PRESSED, event -> {
            if (new KeyCodeCombination(KeyCode.Q, KeyCombination.SHORTCUT_DOWN).match(event)) {
                AppOperationMode.onWindowClose();
                event.consume();
            }
        });

        if (OsType.ofLocal() == OsType.LINUX || OsType.ofLocal() == OsType.MACOS) {
            stage.getScene().addEventHandler(KeyEvent.KEY_PRESSED, event -> {
                if (new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN).match(event)) {
                    AppOperationMode.onWindowClose();
                    event.consume();
                }
            });
        }

        TrackEvent.debug("Window listeners added");
    }

    private void applyState(WindowState state) {
        if (state != null) {
            if (state.maximized) {
                stage.setMaximized(true);
                stage.setWidth(1280);
                stage.setHeight(780);
            } else {
                stage.setX(state.windowX);
                stage.setY(state.windowY);
                stage.setWidth(state.windowWidth);
                stage.setHeight(state.windowHeight);
            }
            TrackEvent.debug("Window loaded saved bounds");
        } else {
            setDefaultSize();
        }
    }

    private void setDefaultSize() {
        int defWidth = 1520;
        int defHeight = 800;

        if (AppProperties.get().getContentWidth() != null) {
            stage.setWidth(AppProperties.get().getContentWidth());
            stage.setHeight(AppProperties.get().getContentHeight());
            return;
        }

        if (AppDistributionType.get() == AppDistributionType.WEBTOP) {
            stage.setWidth(1000);
            stage.setHeight(600);
            return;
        }

        var screens = Screen.getScreens();
        if (screens.size() > 1) {
            stage.setWidth(defWidth);
            stage.setHeight(defHeight);
            return;
        }

        // Check for empty screen bounds if no proper monitor information is available
        var bounds = screens.getFirst().getBounds();
        if (bounds.getWidth() < 300 || bounds.getHeight() < 300) {
            stage.setWidth(1280);
            stage.setHeight(780);
            return;
        }

        var w = Math.min(1280, bounds.getWidth() - 10);
        var h = Math.min(780, bounds.getHeight() - 10);
        stage.setWidth(w);
        stage.setHeight(h);
    }

    private void saveState() {
        if (AppPrefs.get() == null || !AppPrefs.get().saveWindowLocation().get()) {
            return;
        }

        if (AppProperties.get().getContentWidth() != null) {
            return;
        }

        var newState = WindowState.builder()
                .maximized(stage.isMaximized())
                .windowX((int) stage.getX())
                .windowY((int) stage.getY())
                .windowWidth((int) stage.getWidth())
                .windowHeight((int) stage.getHeight())
                .build();
        AppCache.update("windowState", newState);
    }

    private WindowState loadState() {
        if (AppPrefs.get() == null) {
            return null;
        }

        if (!AppPrefs.get().saveWindowLocation().get()) {
            return null;
        }

        if (AppProperties.get().getContentWidth() != null) {
            return null;
        }

        WindowState state = AppCache.getNonNull("windowState", WindowState.class, () -> null);
        if (state == null) {
            return null;
        }

        boolean inBounds = false;
        for (Screen screen : Screen.getScreens()) {
            Rectangle2D visualBounds = screen.getVisualBounds();
            // Check whether the bounds intersect where the intersection is larger than 20 pixels!
            if (state.windowWidth > 40
                    && state.windowHeight > 40
                    && visualBounds.intersects(new Rectangle2D(
                            state.windowX + 20, state.windowY + 20, state.windowWidth - 40, state.windowHeight - 40))) {
                inBounds = true;
                break;
            }
        }
        return inBounds ? state : null;
    }

    @Builder
    @Jacksonized
    @Value
    private static class WindowState {
        boolean maximized;
        int windowX;
        int windowY;
        int windowWidth;
        int windowHeight;
    }
}
