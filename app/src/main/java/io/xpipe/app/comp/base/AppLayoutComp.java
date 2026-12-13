package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.RegionStructure;
import io.xpipe.app.comp.RegionStructureBuilder;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.SidebarLocation;
import io.xpipe.app.terminal.TerminalDockHubManager;
import io.xpipe.app.util.GlobalTimer;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableValue;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ButtonBase;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

public class AppLayoutComp extends RegionStructureBuilder<BorderPane, AppLayoutComp.Structure> {

    @Override
    public Structure createBase() {
        var model = AppLayoutModel.get();
        Map<BaseRegionBuilder<?, ?>, ObservableValue<Boolean>> map = model.getEntries().stream()
                .filter(entry -> entry.comp() != null)
                .collect(Collectors.toMap(
                        // Building all pages at once blocks the platform thread for a while,
                        // so process pending events in between to keep the loading screen responsive
                        entry -> RegionBuilder.<Region>of(() -> {
                            PlatformThread.runNestedLoopIteration();
                            return entry.comp().build();
                        }),
                        entry -> Bindings.createBooleanBinding(
                                () -> {
                                    return Objects.equals(model.getSelected().getValue(), entry);
                                },
                                model.getSelected()),
                        (v1, v2) -> v2,
                        LinkedHashMap::new));

        var pane = new BorderPane();

        var multi = new MultiContentComp(true, map);
        multi.style("background");
        StackPane multiR = (StackPane) multi.build();
        pane.setCenter(multiR);
        TrackEvent.info("Window content comp created");

        var sidebar = new SideMenuBarComp(model.getSelected(), model.getEntries(), model.getQueueEntriesRaw());
        var sidebarR = sidebar.build();
        TrackEvent.info("Window sidebar comp created");

        pane.setLeft(sidebarR);
        Listeners.subscribeWeak(pane, AppPrefs.get().sidebarLocation(), (borderPane, sidebarLocation) -> {
            var sidebarNode = borderPane.getLeft() != null ? borderPane.getLeft() : borderPane.getRight();
            if (sidebarLocation == SidebarLocation.LEFT) {
                borderPane.setRight(null);
                borderPane.setLeft(sidebarNode);
            } else {
                borderPane.setLeft(null);
                borderPane.setRight(sidebarNode);
            }
        });

        pane.addEventHandler(KeyEvent.KEY_PRESSED, event -> {
            sidebarR.getChildrenUnmodifiable().forEach(node -> {
                var shortcut = (KeyCodeCombination) node.getProperties().get("shortcut");
                if (shortcut != null && shortcut.match(event)) {
                    ((ButtonBase) ((Parent) node).getChildrenUnmodifiable().get(1)).fire();
                    event.consume();
                }
            });

            if (new KeyCodeCombination(KeyCode.T, KeyCombination.SHORTCUT_DOWN).match(event)) {
                if (TerminalDockHubManager.get().getEnabled().get()) {
                    TerminalDockHubManager.get().triggerDock();
                    event.consume();
                }
            }
        });
        pane.getStyleClass().add("layout");
        return new Structure(pane, multiR, sidebarR, new ArrayList<>(multiR.getChildren()));
    }

    public record Structure(BorderPane pane, StackPane stack, Region sidebar, List<Node> children)
            implements RegionStructure<BorderPane> {

        public void prepareAddition() {
            stack.getChildren().clear();
            sidebar.setDisable(true);
        }

        public void show() {
            stack.getChildren().add(children.getFirst());
            PlatformThread.runNestedLoopIteration();
            sidebar.setDisable(false);
            stack.requestFocus();

            // Processing the CSS of a page takes a while, even when hidden
            // Attach pages once they get selected or in the background after startup
            for (int i = 1; i < children.size(); i++) {
                var child = children.get(i);
                child.visibleProperty().subscribe(v -> {
                    if (v) {
                        attach(child);
                    }
                });
            }
            GlobalTimer.delay(() -> Platform.runLater(() -> prebuild(1)), Duration.ofSeconds(3));
        }

        private void prebuild(int index) {
            if (index >= children.size() || stack.getScene() == null) {
                return;
            }

            // Spread the work over separate events, so pulses can run in between
            var node = (Region) children.get(index);
            Runnable next = () -> Platform.runLater(() -> prebuild(index + 1));
            if (!node.isVisible() && attach(node)) {
                Platform.runLater(() -> {
                    prelayout(node);
                    next.run();
                });
            } else {
                next.run();
            }
        }

        private void prelayout(Region r) {
            // Hidden pages are unmanaged, so lay them out once at the actual size
            r.resize(stack.getWidth(), stack.getHeight());
            r.layout();
        }

        private boolean attach(Node node) {
            if (stack.getChildren().contains(node)) {
                return false;
            }

            stack.getChildren().add(node);
            return true;
        }

        @Override
        public BorderPane get() {
            return pane;
        }
    }
}
