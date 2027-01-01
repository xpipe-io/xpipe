package io.xpipe.app.util;

import io.xpipe.app.core.*;
import io.xpipe.app.platform.GlobalObjectProperty;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.core.window.AppModifiedStage;
import io.xpipe.app.core.window.AppWindowStyle;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStoreColor;
import io.xpipe.app.storage.DataStoreEntry;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableStringValue;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Scene;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import lombok.Builder;
import lombok.Getter;
import lombok.SneakyThrows;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.time.Duration;
import java.util.Objects;

public class RemoteDesktopWindow {

    private RemoteDesktopWindow(State state) {
        this.state = state;
        this.model = new RemoteDesktopDockView(rect -> rect, () -> nativeWinWindowControl);
    }

    public static void init() {
        State state = AppCache.getNonNull("remoteDesktopWindowState", State.class, () -> null);
        INSTANCE = new RemoteDesktopWindow(state);
        INSTANCE.startStateListener();
    }

    public static void reset() {
        if (INSTANCE == null) {
            return;
        }

        AppCache.update("remoteDesktopWindowState", INSTANCE.state);
        INSTANCE = null;
    }

    private State state;

    @Getter
    private volatile Stage stage;

    private volatile NativeWinWindowControl nativeWinWindowControl;

    @Getter
    private final RemoteDesktopDockView model;

    @Getter
    // Changed by the state update timer while the dock is created
    private final ObjectProperty<RemoteDesktopDockEntry> selected = new GlobalObjectProperty<>();

    @Getter
    private final ObservableList<RemoteDesktopDockEntry> processes = FXCollections.observableArrayList();

    public boolean supportsDocking() {
        return OsType.ofLocal() == OsType.WINDOWS;
    }

    private void createStage() {
        if (stage != null) {
            return;
        }

        stage = new Stage();
        stage.initStyle(StageStyle.UNIFIED);
        var scene = new Scene(new Region());
        AppWindowStyle.setSceneFill(scene);
        stage.setScene(scene);
        scene.setRoot(new RemoteDesktopDockComp().build());
        stage.setWidth(
                AppMainWindow.get() != null ? AppMainWindow.get().getStage().getWidth() : 1280);
        stage.setHeight(
                AppMainWindow.get() != null ? AppMainWindow.get().getStage().getHeight() : 780);
        stage.titleProperty().bind(PlatformThread.sync(createTitle()));

        stage.setOnCloseRequest(event -> {
            if (processes.isEmpty()) {
                return;
            }

            event.consume();

            ThreadHelper.runAsync(() -> {
                AppCache.update("remoteDesktopWindowState", state);
                model.closeAll();
                updateState();
                closeIfEmpty();
            });
        });

        stage.setOnHidden(event -> {
            ThreadHelper.runAsync(() -> {
                synchronized (this) {
                    // The window can already be shown again for a new session
                    if (stage.isShowing()) {
                        return;
                    }
                    model.closeAll();
                }
                updateState();
            });
            event.consume();
        });

        if (AppPrefs.get() != null) {
            stage.opacityProperty().bind(PlatformThread.sync(AppPrefs.get().windowOpacity()));
        }
        AppModifiedStage.prepareStage(stage);
        AppWindowStyle.addIcons(stage);
        AppWindowStyle.addStylesheets(stage.getScene());
        AppWindowStyle.addClickShield(stage);
        AppWindowStyle.addFontSize(scene);
        AppWindowStyle.addNavigationPseudoClasses(scene);
        AppThemeHandler.initThemeHandlers(stage);

        stage.outputScaleXProperty().addListener((observable, oldValue, newValue) -> {
            ThreadHelper.runAsync(() -> {
                for (var entry : model.getEntries()) {
                    if (entry.isExternal()) {
                        entry.getProcess().updateScale(getScreenScale());
                    }
                }
            });
        });

        setupWindowListeners();
    }

    // The scale of the screen the window is on
    public double getScreenScale() {
        var s = stage;
        return s != null && s.getOutputScaleX() > 0 ? s.getOutputScaleX() : AppDisplayScale.getScreenScale();
    }

    private void applyStageState() {
        if (state != null) {
            if (state.maximized) {
                stage.setMaximized(true);
            } else {
                stage.setX(state.windowX);
                stage.setY(state.windowY);
                stage.setWidth(state.windowWidth);
                stage.setHeight(state.windowHeight);
                stage.setMaximized(false);
            }
        }
    }

    @SneakyThrows
    public synchronized void show() {
        var wasShowing = stage != null && stage.isShowing();
        PlatformThread.runLaterIfNeededBlocking(() -> {
            if (wasShowing) {
                stage.setIconified(false);
                stage.requestFocus();
                return;
            }

            createStage();
            applyStageState();
            stage.show();

            if (supportsDocking()) {
                nativeWinWindowControl = new NativeWinWindowControl(stage);
                nativeWinWindowControl.setWindowsTransitionsEnabled(false);
            }
        });

        if (supportsDocking() && !wasShowing) {
            var deadline = System.currentTimeMillis() + 5000;
            while (getDockBounds() == null) {
                if (!stage.isShowing() || System.currentTimeMillis() > deadline) {
                    throw new IllegalStateException("Remote desktop window dock did not become available");
                }
                ThreadHelper.sleep(10);
            }

            // The first reported bounds can be from a preliminary layout pass, e.g. the minimum size before the
            // stage is maximized, so wait until they have settled as clients use them for the initial resolution
            var last = getDockBounds();
            var stableSince = System.currentTimeMillis();
            while (System.currentTimeMillis() - stableSince < 300 && System.currentTimeMillis() < deadline) {
                ThreadHelper.sleep(25);
                var current = getDockBounds();
                if (!Objects.equals(current, last)) {
                    last = current;
                    stableSince = System.currentTimeMillis();
                }
            }
        }
    }

    public void focus() {
        ThreadHelper.runFailableAsync(() -> {
            model.focus();
        });
    }

    public void select(RemoteDesktopDockEntry entry) {
        ThreadHelper.runFailableAsync(() -> {
            model.select(entry);
            selected.set(entry);
        });
    }

    public void move(RemoteDesktopDockEntry entry, RemoteDesktopDockEntry target, boolean after) {
        // The tab bar is rebuilt on changes, which can't happen while it is still handling the drop
        ThreadHelper.runAsync(() -> {
            model.move(entry, target, after);
            updateState();
        });
    }

    public void moveToEnd(RemoteDesktopDockEntry entry) {
        ThreadHelper.runAsync(() -> {
            model.moveTo(entry, Integer.MAX_VALUE);
            updateState();
        });
    }

    public void detach() {
        var entry = getSelected().getValue();
        if (entry == null || !entry.isExternal()) {
            return;
        }

        ThreadHelper.runFailableAsync(() -> {
            // The dock window can only close afterwards, as that would destroy the session window with it
            if (!entry.getProcess().detach()) {
                return;
            }

            model.untrack(entry);
            updateState();
            closeIfEmpty();
        });
    }

    public void close(RemoteDesktopDockEntry entry, boolean closeWindowIfNeeded) {
        model.closeWindow(entry);
        if (closeWindowIfNeeded) {
            updateState();
            closeIfEmpty();
        }
    }

    public void reconnect() {
        var toRestart = getSelected().getValue();
        if (toRestart == null) {
            return;
        }

        ThreadHelper.runFailableAsync(() -> {
            var before = model.getEntries();
            var index = before.indexOf(toRestart);
            close(toRestart, false);
            try {
                toRestart.getEntry().getProvider().launch(toRestart.getEntry()).run();
            } finally {
                // The launch can fail, be cancelled, or open the session outside of the dock
                closeIfEmpty();
            }

            // The new session is added at the end, so put it back where the old one was
            if (index != -1) {
                model.getEntries().stream()
                        .filter(e -> !before.contains(e) && e.getEntry().equals(toRestart.getEntry()))
                        .findFirst()
                        .ifPresent(e -> {
                            model.moveTo(e, index);
                            updateState();
                        });
            }
        });
    }

    public RemoteDesktopDockEntry trackInternal(
            String name, String icon, DataStoreColor color, DataStoreEntry e, RemoteDesktopDockContentEntry entry) {
        var toTrack = new RemoteDesktopDockEntry(name, icon, color, e, null, entry);
        track(toTrack);
        return toTrack;
    }

    private void track(RemoteDesktopDockEntry entry) {
        // This can take a while for an internal session, so it should not block other ones
        if (!model.init(entry)) {
            closeIfEmpty();
            return;
        }

        synchronized (this) {
            // The window can close while a session is connecting, e.g. when the last tab is closed or detached
            if (!stage.isShowing()) {
                try {
                    show();
                } catch (Throwable t) {
                    // The session would stay connected without any way to close it
                    model.closeSession(entry);
                    throw t;
                }
            }
            model.track(entry);
        }
    }

    /**
     * Tracks a native window that lives in this process.
     */
    public RemoteDesktopDockEntry trackNative(
            String name, String icon, DataStoreColor color, DataStoreEntry e, ControllableWindowProcess process) {
        var entry = new RemoteDesktopDockEntry(name, icon, color, e, process, null);
        track(entry);
        return entry;
    }

    private ObservableStringValue createTitle() {
        return Bindings.createStringBinding(
                () -> {
                    var selected = this.selected.get();
                    if (selected == null) {
                        return "XPipe - Remote Desktop Connection";
                    }

                    var name = selected.getName();
                    return name + " - Remote Desktop Connection";
                },
                selected);
    }

    private void startStateListener() {
        GlobalTimer.scheduleUntil(Duration.ofMillis(200), false, () -> {
            if (stage == null) {
                return false;
            }

            updateState();
            return false;
        });
    }

    private void updateState() {
        if (AppOperationMode.isInShutdown()) {
            return;
        }

        var removed = model.clearDead();
        DerivedObservableList.wrap(processes, true).setContent(model.getEntries());
        selected.set(model.getSelected());
        if (removed) {
            // Async, as the timer should not wait for a window that is being shown
            ThreadHelper.runAsync(this::closeIfEmpty);
        }
    }

    // The window is shown before a session is tracked, so it doesn't close by itself while it is empty. Must not be
    // called on the platform thread, as that one is needed by a thread showing the window
    public synchronized void closeIfEmpty() {
        // The list of processes is only updated later for a new session
        if (stage != null && model.getEntries().isEmpty()) {
            PlatformThread.runLaterIfNeededBlocking(() -> {
                stage.hide();
            });
        }
    }

    private void onWindowStateChange() {
        if (!stage.isShowing()) {
            return;
        }

        if (stage.isMaximized()) {
            // Keep the previous normal bounds if there are any, otherwise the maximized ones are the best we have
            state = state != null
                    ? state.toBuilder().maximized(true).build()
                    : new State(true, stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
            return;
        }

        state = new State(false, stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
    }

    private void setupWindowListeners() {
        stage.xProperty().addListener((c, o, n) -> {
            onWindowStateChange();
        });
        stage.yProperty().addListener((c, o, n) -> {
            onWindowStateChange();
        });
        stage.widthProperty().addListener((c, o, n) -> {
            onWindowStateChange();
        });
        stage.heightProperty().addListener((c, o, n) -> {
            onWindowStateChange();
        });
        stage.maximizedProperty().addListener((c, o, n) -> {
            onWindowStateChange();
        });
    }

    public Rect getDockBounds() {
        return model.getViewBounds();
    }

    private static RemoteDesktopWindow INSTANCE;

    public static RemoteDesktopWindow get() {
        return INSTANCE;
    }

    @Builder(toBuilder = true)
    @Jacksonized
    @Value
    public static class State {
        boolean maximized;
        double windowX;
        double windowY;
        double windowWidth;
        double windowHeight;
    }
}
