package io.xpipe.app.comp.base;

import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionStructure;
import io.xpipe.app.comp.RegionStructureBuilder;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.util.GlobalTimer;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.css.PseudoClass;
import javafx.scene.Node;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.skin.ScrollPaneSkin;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Subscription;

import lombok.Setter;
import lombok.Value;

import java.time.Duration;
import java.util.*;
import java.util.function.Function;

public class ListBoxViewComp<T> extends RegionStructureBuilder<Region, ListBoxViewComp.Structure> {

    private static final PseudoClass ODD = PseudoClass.getPseudoClass("odd");
    private static final PseudoClass EVEN = PseudoClass.getPseudoClass("even");
    private static final PseudoClass FIRST = PseudoClass.getPseudoClass("first");
    private static final PseudoClass LAST = PseudoClass.getPseudoClass("last");

    private final ObservableList<T> shown;
    private final ObservableList<T> all;

    private final Function<T, BaseRegionBuilder<?, ?>> compFunction;
    private final boolean scrollBar;

    @Setter
    private boolean visibilityControl = false;

    @Setter
    private boolean fixScrollReset = false;

    public ListBoxViewComp(
            ObservableList<T> shown,
            ObservableList<T> all,
            Function<T, BaseRegionBuilder<?, ?>> compFunction,
            boolean scrollBar) {
        this.shown = shown;
        this.all = all;
        this.compFunction = compFunction;
        this.scrollBar = scrollBar;
    }

    @Override
    public Structure createBase() {
        Map<T, Region> cache = new IdentityHashMap<>();

        VBox vbox = new VBox();
        vbox.getStyleClass().add("list-box-content");
        vbox.setFocusTraversable(false);

        Region root;
        ScrollPane scrollPane = null;
        if (scrollBar) {
            var scroll = new ScrollPane(vbox);
            scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.ALWAYS);
            scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            scroll.setFitToWidth(true);

            scroll.setSkin(new ScrollPaneSkin(scroll));
            ScrollBar bar = (ScrollBar) scroll.lookup(".scroll-bar:vertical");
            bar.visibleAmountProperty().subscribe(v -> {
                // Check for rounding and accuracy issues
                // It might not be exactly equal to 1.0
                var notNeeded = v.doubleValue() > 0.99;
                bar.pseudoClassStateChanged(PseudoClass.getPseudoClass("hidden"), notNeeded);
            });
            root = scroll;
            scrollPane = scroll;
        } else {
            // A non-scrolling ScrollPane would only add a lot of nodes that have to be styled
            root = vbox;
        }
        root.getStyleClass().add("list-box-view-comp");

        refresh(vbox, shown, all, cache);

        var hasScene = root.sceneProperty().map(scene -> true).orElse(false);

        root.sceneProperty().subscribe(scene -> {
            if (scene != null) {
                refresh(vbox, shown, all, cache);
            }
        });

        Listeners.attachList(hasScene, shown, () -> {
            Platform.runLater(() -> {
                refresh(vbox, shown, all, cache);
            });
        });

        var struc = new Structure(root, scrollPane, vbox);
        registerVisibilityListeners(struc, hasScene);
        return struc;
    }

    @Value
    public static class Structure implements RegionStructure<Region> {

        Region root;
        ScrollPane scrollPane;
        VBox content;

        @Override
        public Region get() {
            return root;
        }
    }

    private void registerVisibilityListeners(Structure struc, ObservableValue<Boolean> hasScene) {
        if (!visibilityControl) {
            return;
        }

        var vbox = struc.getContent();
        var scroll = struc.getScrollPane();

        var dirty = new SimpleBooleanProperty();
        // Runs after the layout pass, so that items that moved into view are shown in the same frame
        var update = new Runnable() {

            private long delayThresholdCrossed;

            @Override
            public void run() {
                if (!dirty.get()) {
                    return;
                }

                var ms = System.nanoTime() / 1_000_000;
                if (ms < delayThresholdCrossed + Math.floorMod(super.hashCode(), 100)) {
                    Platform.requestNextPulse();
                    return;
                }
                delayThresholdCrossed = ms;

                dirty.set(false);
                updateVisibilities(struc);
            }
        };
        dirty.addListener((observable, oldValue, newValue) -> {
            if (newValue && vbox.getScene() != null) {
                Platform.requestNextPulse();
            }
        });

        if (fixScrollReset && scroll != null) {
            var normalNavigationState = PseudoClass.getPseudoClass("normal-navigation");
            scroll.vvalueProperty().addListener((observable, oldValue, newValue) -> {
                var scene = scroll.getScene();
                if (scene == null || scene.getWindow() == null) {
                    return;
                }

                var normalNavigation = scene.getRoot().getPseudoClassStates().contains(normalNavigationState);
                if (!normalNavigation) {
                    return;
                }

                // Fix scrollbar resetting on fast scroll
                // If one node within has focus and moves out of focus fast,
                // the scrollbar will try to focus another one and move it into view
                // This can result in flicker when scrolling fast enough
                var hasWindowFocus = scene.getWindow().isFocused();
                // Content size changes also adjust the scroll value, e.g. when options are shown while typing
                // A focused node that is still in view should keep its focus then
                var focusOwner = scene.getFocusOwner();
                var focusInView = scroll.isFocusWithin()
                        && focusOwner != null
                        && focusOwner != scroll
                        && scroll.localToScene(scroll.getLayoutBounds())
                                .intersects(focusOwner.localToScene(focusOwner.getLayoutBounds()));
                if ((scroll.isFocusWithin() && !focusInView) || !hasWindowFocus) {
                    scroll.requestFocus();
                }
                dirty.set(true);
            });
        }

        if (scroll != null) {
            scroll.heightProperty().addListener((observable, oldValue, newValue) -> {
                dirty.set(true);
            });
        }
        vbox.heightProperty().addListener((observable, oldValue, newValue) -> {
            dirty.set(true);
        });
        vbox.getChildren().addListener((ListChangeListener<? super Node>) (change) -> {
            dirty.set(true);
            Platform.runLater(() -> {
                dirty.set(true);
            });
            GlobalTimer.delay(
                    () -> {
                        Platform.runLater(() -> {
                            dirty.set(true);
                        });
                    },
                    Duration.ofMillis(50));
        });
        Listeners.listenList(hasScene, shown, change -> {
            dirty.set(true);
            Platform.runLater(() -> {
                dirty.set(true);
            });
        });
        // We can't directly listen to any parent element changing visibility, so this is a compromise
        if (AppLayoutModel.get() != null) {
            Listeners.attach(hasScene, AppLayoutModel.get().getSelected(), () -> {
                dirty.set(true);
            });
        }

        Listeners.attach(hasScene, BrowserFullSessionModel.DEFAULT.getSelectedEntry(), () -> {
            dirty.set(true);
        });

        var sceneSubscriptions = new ArrayList<Subscription>();
        vbox.sceneProperty().addListener((observable, oldValue, newValue) -> {
            dirty.set(true);

            // Clear all listeners for nodes on any scene change
            sceneSubscriptions.forEach(Subscription::unsubscribe);
            sceneSubscriptions.clear();

            if (oldValue != null) {
                oldValue.removePostLayoutPulseListener(update);
            }

            if (newValue == null) {
                return;
            }

            newValue.addPostLayoutPulseListener(update);
            // The dirty flag might have already been set while not in a scene
            Platform.requestNextPulse();

            Node c = vbox;
            do {
                var minY = new SimpleDoubleProperty();
                var maxY = new SimpleDoubleProperty();

                sceneSubscriptions.add(c.boundsInParentProperty().subscribe(v -> {
                    if (Math.abs(minY.get() - v.getMinY()) > 5.0) {
                        minY.set(v.getMinY());
                        dirty.set(true);
                    }
                    if (Math.abs(maxY.get() - v.getMaxY()) > 5.0) {
                        maxY.set(v.getMaxY());
                        dirty.set(true);
                    }
                }));

                // Don't listen to root node changes, we don't need that
            } while ((c = c.getParent()) != null && c.getParent() != null);

            sceneSubscriptions.add(newValue.heightProperty().subscribe((oldHeight, newHeight) -> {
                dirty.set(true);
            }));
        });
    }

    private boolean isVisible(Structure struc, Node node) {
        var pane = struc.getRoot();
        var box = struc.getContent();
        if (pane.getScene() == null || box.getScene() == null || node.getScene() == null) {
            return false;
        }

        var paneHeight = pane.getHeight();
        var vvalue = struc.getScrollPane() != null ? struc.getScrollPane().getVvalue() : 0.0;
        // The vvalue maps to the viewport top within the scrollable range, not to its center
        var viewportTop = vvalue * Math.max(0.0, box.getBoundsInLocal().getHeight() - paneHeight);
        // Preload items at the edges
        var margin = paneHeight * 0.5;
        var minBoundsHeight = viewportTop - margin;
        var maxBoundsHeight = viewportTop + paneHeight + margin;

        var nodeMinHeight = node.getBoundsInParent().getMinY();
        var nodeMaxHeight = node.getBoundsInParent().getMaxY();

        // There are some rounding errors when display scaling is enabled,
        // so don't check for 0.0
        if (paneHeight < 5.0
                || box.getHeight() < 5.0
                || ((Region) node).getHeight() < 5.0
                || nodeMinHeight == nodeMaxHeight) {
            return false;
        }

        if (nodeMaxHeight < minBoundsHeight) {
            // Use soft buffer zone to keep items visible a bit if moved out
            // This prevents jittering when display scaling causes rounding errors around the edges
            var useBufferZone = node.isVisible() && minBoundsHeight - nodeMaxHeight < 30.0;
            if (!useBufferZone) {
                return false;
            }
        }

        if (nodeMinHeight > maxBoundsHeight) {
            // Use soft buffer zone to keep items visible a bit if moved out
            // This prevents jittering when display scaling causes rounding errors around the edges
            var useBufferZone = node.isVisible() && nodeMinHeight - maxBoundsHeight < 30.0;
            if (!useBufferZone) {
                return false;
            }
        }

        if (pane.getScene().getHeight() > 300) {
            var sceneNodeBounds = node.localToScene(node.getBoundsInLocal());
            // Add some margin to preload
            if (sceneNodeBounds.getMaxY() < -300
                    || sceneNodeBounds.getMinY() > pane.getScene().getHeight() + 300) {
                return false;
            }
        }

        return true;
    }

    private void updateVisibilities(Structure struc) {
        if (!visibilityControl) {
            return;
        }

        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Not in FxApplication thread");
        }

        var vbox = struc.getContent();
        if (!struc.getRoot().isVisible() || !vbox.isVisible()) {
            return;
        }

        int count = 0;
        for (Node child : vbox.getChildren()) {
            var v = isVisible(struc, child);
            child.setVisible(v);
            if (v) {
                count++;
            }
        }

        //                if (count > 0) {
        //                    System.out.println("Visible: " + count);
        //                }
    }

    private void refresh(VBox vbox, List<? extends T> shown, List<? extends T> all, Map<T, Region> cache) {
        Runnable update = () -> {
            if (!Platform.isFxApplicationThread()) {
                throw new IllegalStateException("Not in FxApplication thread");
            }

            // Must use identity like the cache, otherwise replaced but equal values keep their old cache entry
            Set<T> set = Collections.newSetFromMap(new IdentityHashMap<>());
            // These lists might diverge on updates, so add both
            synchronized (shown) {
                set.addAll(shown);
            }
            synchronized (all) {
                set.addAll(all);
            }
            // Clear cache of unused values
            cache.keySet().retainAll(set);

            // Use copy to prevent concurrent modifications and to not synchronize to long
            List<T> shownCopy;
            synchronized (shown) {
                shownCopy = new ArrayList<>(shown);
            }
            List<Region> newShown = shownCopy.stream()
                    .map(v -> {
                        if (!cache.containsKey(v)) {
                            var comp = compFunction.apply(v);
                            if (comp != null) {
                                var r = comp.build();
                                if (visibilityControl) {
                                    r.setVisible(false);
                                }
                                cache.put(v, r);
                            } else {
                                cache.put(v, null);
                            }
                        }

                        return cache.get(v);
                    })
                    .filter(region -> region != null)
                    .toList();

            if (vbox.getChildren().equals(newShown)) {
                return;
            }

            for (int i = 0; i < newShown.size(); i++) {
                var r = newShown.get(i);
                r.pseudoClassStateChanged(ODD, i % 2 != 0);
                r.pseudoClassStateChanged(EVEN, i % 2 == 0);
                r.pseudoClassStateChanged(FIRST, i == 0);
                r.pseudoClassStateChanged(LAST, i == newShown.size() - 1);
            }

            var d = DerivedObservableList.wrap(vbox.getChildren(), true);
            d.setContent(newShown);
        };
        update.run();
    }
}
