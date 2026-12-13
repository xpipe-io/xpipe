package io.xpipe.app.util;

import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.core.AppLayoutModel;

import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class WindowDockComp<T extends WindowDockListener> extends SimpleRegionBuilder {

    protected final T model;

    public WindowDockComp(T model) {
        this.model = model;
    }

    @Override
    protected Region createSimple() {
        var stack = new StackPane();
        stack.setPickOnBounds(false);
        stack.boundsInParentProperty().addListener((observable, oldValue, newValue) -> {
            update(stack);
        });
        stack.setMinWidth(100);
        stack.setMinHeight(100);
        setupListeners(stack);
        return stack;
    }

    protected void setupListeners(StackPane stack) {
        // Ancestors can move without changing the bounds of this node, e.g. when the sidebar location is changed
        stack.localToSceneTransformProperty().addListener((observable, oldValue, newValue) -> {
            update(stack);
        });

        var bounds = new ChangeListener<Bounds>() {
            @Override
            public void changed(ObservableValue<? extends Bounds> observable, Bounds oldValue, Bounds newValue) {
                update(stack);
            }
        };
        var scale = new ChangeListener<Number>() {
            @Override
            public void changed(ObservableValue<? extends Number> observable, Number oldValue, Number newValue) {
                GlobalTimer.delay(
                        () -> {
                            Platform.runLater(() -> {
                                update(stack);
                            });
                        },
                        Duration.ofMillis(500));
            }
        };
        var update = new ChangeListener<Number>() {
            @Override
            public void changed(ObservableValue<? extends Number> observable, Number oldValue, Number newValue) {
                update(stack);
            }
        };
        var maximized = new ChangeListener<Boolean>() {
            @Override
            public void changed(ObservableValue<? extends Boolean> observable, Boolean oldValue, Boolean newValue) {
                update(stack);
            }
        };
        var iconified = new ChangeListener<Boolean>() {
            @Override
            public void changed(ObservableValue<? extends Boolean> observable, Boolean oldValue, Boolean newValue) {
                if (newValue) {
                    ThreadHelper.runAsync(() -> {
                        model.onWindowMinimize();
                    });
                } else {
                    Platform.runLater(() -> {
                        ThreadHelper.runAsync(() -> {
                            model.onWindowShow();
                        });
                    });
                }
            }
        };
        var show = new EventHandler<WindowEvent>() {
            @Override
            public void handle(WindowEvent event) {
                GlobalTimer.delay(
                        () -> {
                            Platform.runLater(() -> {
                                update(stack);
                            });
                        },
                        Duration.ofMillis(100));
            }
        };
        var hide = new EventHandler<WindowEvent>() {
            @Override
            public void handle(WindowEvent event) {
                ThreadHelper.runAsync(() -> {
                    model.onClose();
                });
            }
        };

        // Updates are skipped while hidden, so catch up once the page is shown again
        var page = new ChangeListener<AppLayoutModel.Entry>() {
            @Override
            public void changed(
                    ObservableValue<? extends AppLayoutModel.Entry> observable,
                    AppLayoutModel.Entry oldValue,
                    AppLayoutModel.Entry newValue) {
                var scene = stack.getScene();
                if (scene == null) {
                    return;
                }

                // The newly shown nodes are only laid out in the next pulse
                scene.addPostLayoutPulseListener(new Runnable() {
                    @Override
                    public void run() {
                        scene.removePostLayoutPulseListener(this);
                        update(stack);
                    }
                });
            }
        };
        var parent = new AtomicReference<Parent>();
        stack.sceneProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue == null) {
                AppLayoutModel.get().getSelected().removeListener(page);
                var s = (Stage) oldValue.getWindow();
                s.xProperty().removeListener(update);
                s.yProperty().removeListener(update);
                s.widthProperty().removeListener(update);
                s.heightProperty().removeListener(update);
                s.maximizedProperty().removeListener(maximized);
                s.iconifiedProperty().removeListener(iconified);
                s.removeEventFilter(WindowEvent.WINDOW_SHOWN, show);
                s.removeEventFilter(WindowEvent.WINDOW_CLOSE_REQUEST, hide);
                s.removeEventFilter(WindowEvent.WINDOW_HIDDEN, hide);
                s.outputScaleXProperty().removeListener(scale);
                if (parent.get() != null) {
                    parent.get().boundsInParentProperty().removeListener(bounds);
                    parent.set(null);
                }
            } else {
                var s = (Stage) newValue.getWindow();
                s.xProperty().addListener(update);
                s.yProperty().addListener(update);
                s.widthProperty().addListener(update);
                s.heightProperty().addListener(update);
                s.maximizedProperty().addListener(maximized);
                s.iconifiedProperty().addListener(iconified);
                s.outputScaleXProperty().addListener(scale);
                s.addEventFilter(WindowEvent.WINDOW_SHOWN, show);
                s.addEventFilter(WindowEvent.WINDOW_CLOSE_REQUEST, hide);
                s.addEventFilter(WindowEvent.WINDOW_HIDDEN, hide);
                // As in practice this node is wrapped in another stack pane
                // We have to listen to the parent bounds to actually receive bounds changes
                stack.getParent().boundsInParentProperty().addListener(bounds);
                parent.set(stack.getParent());
                AppLayoutModel.get().getSelected().addListener(page);
                update(stack);
            }
        });
    }

    private final AtomicInteger syncCounter = new AtomicInteger();

    protected void update(Region region) {
        var currentCounter = syncCounter.incrementAndGet();

        if (region.getScene() == null || region.getScene().getWindow() == null) {
            return;
        }

        // Hidden nodes are not laid out anymore, so their bounds can be outdated
        for (Node n = region; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return;
            }
        }

        var bounds = region.localToScene(region.getBoundsInLocal());
        var p = region.getPadding();
        var sx = region.getScene().getWindow().getOutputScaleX();
        var sy = region.getScene().getWindow().getOutputScaleY();

        var scene = region.getScene();
        var handle = NativeWinWindowControl.byWindow(region.getScene().getWindow());
        if (handle.isEmpty()) {
            return;
        }

        ThreadHelper.runAsync(() -> {
            var windowRect = new NativeWinWindowControl(handle.get()).getBounds();
            if (windowRect.getX() == 0.0
                    && windowRect.getY() == 0.0
                    && windowRect.getW() == 0
                    && windowRect.getH() == 0) {
                return;
            }

            var xPadding = ((bounds.getMinX() + p.getLeft() + scene.getX()) * sx);
            var yPadding = ((bounds.getMinY() + p.getTop() + scene.getY()) * sy);
            var x = windowRect.getX() + xPadding;
            var y = windowRect.getY() + yPadding;
            var w = (bounds.getWidth() * sx) - p.getRight() - p.getLeft();
            var h = (bounds.getHeight() * sy) - p.getBottom() - p.getTop();

            if (x + w > windowRect.getX() + windowRect.getW()) {
                x = windowRect.getX() + 10;
                w = windowRect.getW() - 20;
            }
            if (y + h > windowRect.getY() + windowRect.getH()) {
                y = windowRect.getY() + 10;
                h = windowRect.getH() - 20;
            }

            synchronized (this) {
                if (syncCounter.get() == currentCounter) {
                    model.resizeView(
                            (int) Math.round(x), (int) Math.round(y), (int) Math.round(w), (int) Math.round(h));
                }
            }
        });
    }
}
