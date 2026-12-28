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
import javafx.beans.binding.BooleanBinding;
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

import lombok.Value;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

public class AppLayoutComp extends RegionStructureBuilder<BorderPane, AppLayoutComp.Structure> {

    @Override
    public Structure createBase() {
        var model = AppLayoutModel.get();
        var pages = model.getEntries().stream()
                .filter(entry -> entry.comp() != null)
                .map(entry -> new Page(entry))
                .toList();

        var pane = new BorderPane();

        var stack = new StackPane();
        stack.getStyleClass().add("background");
        stack.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                pages.stream()
                        .filter(page -> page.region != null && page.selected.get())
                        .findFirst()
                        .ifPresent(page -> page.region.requestFocus());
            }
        });

        // Only build the first page here, building all of them blocks the platform thread for too long
        PlatformThread.runNestedLoopIteration();
        pages.getFirst().build();
        pane.setCenter(stack);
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

            if (new KeyCodeCombination(KeyCode.T, KeyCombination.SHORTCUT_DOWN).match(event)
                    && TerminalDockHubManager.get().getEnabled().get()) {
                TerminalDockHubManager.get().triggerDock();
                event.consume();
            }
        });
        pane.getStyleClass().add("layout");
        return new Structure(pane, stack, sidebarR, pages);
    }

    private static class Page {

        private final AppLayoutModel.Entry entry;
        private final BooleanBinding selected;
        private Region region;

        private Page(AppLayoutModel.Entry entry) {
            var model = AppLayoutModel.get();
            this.entry = entry;
            this.selected = Bindings.createBooleanBinding(
                    () -> {
                        return Objects.equals(model.getSelected().getValue(), entry);
                    },
                    model.getSelected());
        }

        private boolean build() {
            if (region != null) {
                return false;
            }

            region = entry.comp().build();
            region.setManaged(selected.get());
            region.setVisible(selected.get());
            return true;
        }
    }

    @Value
    public static class Structure implements RegionStructure<BorderPane> {

        BorderPane pane;
        StackPane stack;
        Region sidebar;
        List<Page> pages;

        @Override
        public BorderPane get() {
            return pane;
        }

        public void prepareAddition() {
            sidebar.setDisable(true);
        }

        public void show() {
            attach(pages.getFirst());
            PlatformThread.runNestedLoopIteration();
            sidebar.setDisable(false);
            stack.requestFocus();

            for (var page : pages) {
                update(page, page.selected.get(), false);
                page.selected.addListener((observable, oldValue, newValue) -> {
                    PlatformThread.runLaterIfNeeded(() -> {
                        update(page, newValue, newValue);
                    });
                });
            }
            GlobalTimer.delay(() -> Platform.runLater(() -> prebuild(1)), Duration.ofSeconds(3));
        }

        private void update(Page page, boolean selected, boolean focus) {
            // Don't build pages for a layout that is no longer shown
            if (selected && stack.getScene() != null) {
                attach(page);
            }

            if (page.region == null) {
                return;
            }

            page.region.setManaged(selected);
            page.region.setVisible(selected);
            if (focus) {
                Platform.runLater(() -> {
                    page.region.requestFocus();
                });
            }
        }

        private void prebuild(int index) {
            if (index >= pages.size() || stack.getScene() == null) {
                return;
            }

            // Spread the work over separate events, so pulses can run in between
            var page = pages.get(index);
            if (page.build()) {
                Platform.runLater(() -> prebuild(index));
                return;
            }

            Runnable next = () -> Platform.runLater(() -> prebuild(index + 1));
            if (!page.region.isVisible() && attach(page)) {
                Platform.runLater(() -> {
                    prelayout(page.region);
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

        private boolean attach(Page page) {
            page.build();
            if (stack.getChildren().contains(page.region)) {
                return false;
            }

            stack.getChildren().add(page.region);
            return true;
        }
    }
}
