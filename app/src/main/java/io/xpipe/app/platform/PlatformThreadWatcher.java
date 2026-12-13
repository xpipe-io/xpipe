package io.xpipe.app.platform;

import io.xpipe.app.core.AppProperties;

import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.SetChangeListener;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

public class PlatformThreadWatcher {

    private static final Set<Window> windows = new HashSet<>();
    private static final Set<Node> nodes = new HashSet<>();
    private static final Set<Node> watchedNodes = Collections.newSetFromMap(new WeakHashMap<>());
    // Reuse listener for everything. Disabling generics allows that
    @SuppressWarnings("rawtypes")
    private static final ChangeListener listener = new ChangeListener() {

        @Override
        public void changed(ObservableValue observableValue, Object o, Object t1) {
            checkPlatformThread();
        }
    };

    @SuppressWarnings("rawtypes")
    private static final ListChangeListener listListener = new ListChangeListener() {

        @Override
        public void onChanged(Change change) {
            checkPlatformThread();
        }
    };

    @SuppressWarnings("rawtypes")
    private static final SetChangeListener setListener = new SetChangeListener() {

        @Override
        public void onChanged(Change change) {
            checkPlatformThread();
        }
    };

    public static void init() {
        if (!AppProperties.get().isDebugPlatformThreadAccess()) {
            return;
        }

        Window.getWindows().addListener((ListChangeListener<? super Window>) change -> {
            for (Window window : change.getList()) {
                if (!windows.add(window)) {
                    continue;
                }

                // Menu items are not nodes, so the scene graph watching does not cover them
                if (window instanceof ContextMenu cm) {
                    cm.showingProperty().subscribe(showing -> {
                        toggleListeners(List.of(), List.<ObservableList<?>>of(cm.getItems()), showing);
                        changeMenuItemsState(cm.getItems(), showing);
                    });
                }

                window.sceneProperty().subscribe(scene -> {
                    if (scene == null) {
                        return;
                    }

                    scene.rootProperty().subscribe(root -> {
                        if (root != null) {
                            watchPlatformThreadChanges(root);
                        }
                    });
                });
            }
        });
    }

    private static void watchPlatformThreadChanges(Node node) {
        watchGraph(node, c -> {
            changeState(c, c.getScene() != null);
            c.sceneProperty().addListener((observable, oldValue, newValue) -> {
                if (oldValue != null && newValue != null) {
                    return;
                }

                changeState(c, newValue != null);
            });
        });
    }

    @SuppressWarnings("unchecked")
    private static void changeState(Node c, boolean add) {
        if (add && !nodes.add(c)) {
            return;
        }

        if (!add) {
            nodes.remove(c);
        }

        if (add) {
            c.getPseudoClassStates().addListener(setListener);
        } else {
            c.getPseudoClassStates().removeListener(setListener);
        }
        toggleListeners(getWatchedProperties(c), getWatchedLists(c), add);
    }

    private static void changeMenuItemsState(List<MenuItem> items, boolean add) {
        for (var item : items) {
            var props = List.<ObservableValue<?>>of(
                    item.textProperty(), item.graphicProperty(), item.visibleProperty(), item.disableProperty());
            var lists = item instanceof Menu m ? List.<ObservableList<?>>of(m.getItems()) : List.<ObservableList<?>>of();
            toggleListeners(props, lists, add);
            if (item instanceof Menu m) {
                changeMenuItemsState(m.getItems(), add);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void toggleListeners(List<ObservableValue<?>> props, List<ObservableList<?>> lists, boolean add) {
        for (var o : props) {
            if (add) {
                o.addListener(listener);
            } else {
                o.removeListener(listener);
            }
        }
        for (var l : lists) {
            if (add) {
                l.addListener(listListener);
            } else {
                l.removeListener(listListener);
            }
        }
    }

    private static List<ObservableList<?>> getWatchedLists(Node c) {
        var list = new ArrayList<ObservableList<?>>();
        list.add(c.getStyleClass());

        if (c instanceof Parent p) {
            list.add(p.getChildrenUnmodifiable());
        }

        if (c instanceof ListView<?> v) {
            list.add(v.getItems());
        }

        if (c instanceof TableView<?> v) {
            list.add(v.getItems());
        }

        if (c instanceof ComboBox<?> v) {
            list.add(v.getItems());
        }

        if (c instanceof TabPane p) {
            list.add(p.getTabs());
        }

        list.removeIf(Objects::isNull);
        return list;
    }

    private static List<ObservableValue<?>> getWatchedProperties(Node c) {
        var list = new ArrayList<ObservableValue<?>>(List.of(
                c.disableProperty(),
                c.visibleProperty(),
                c.boundsInParentProperty(),
                c.managedProperty(),
                c.opacityProperty(),
                c.accessibleHelpProperty(),
                c.accessibleTextProperty(),
                c.styleProperty()));

        if (c instanceof Region r) {
            list.addAll(List.of(
                    r.prefWidthProperty(),
                    r.minWidthProperty(),
                    r.maxWidthProperty(),
                    r.prefHeightProperty(),
                    r.minHeightProperty(),
                    r.maxHeightProperty(),
                    r.paddingProperty()));
        }

        if (c instanceof Labeled l) {
            list.addAll(List.of(l.textProperty(), l.graphicProperty(), l.fontProperty()));
        }

        if (c instanceof TextInputControl t) {
            list.addAll(List.of(t.textProperty(), t.fontProperty()));
        }

        if (c instanceof Text t) {
            list.addAll(List.of(t.textProperty(), t.fontProperty()));
        }

        if (c instanceof ImageView v) {
            list.add(v.imageProperty());
        }

        if (c instanceof ListView<?> v) {
            list.add(v.itemsProperty());
        }

        if (c instanceof TableView<?> v) {
            list.add(v.itemsProperty());
        }

        if (c instanceof ComboBox<?> v) {
            list.add(v.itemsProperty());
        }

        if (c instanceof TabPane p) {
            for (var tab : p.getTabs()) {
                list.addAll(List.of(
                        tab.contentProperty(), tab.textProperty(), tab.graphicProperty(), tab.disableProperty()));
            }
        }

        return list;
    }

    private static void watchGraph(Node node, Consumer<Node> callback) {
        // Listeners stay registered for the node's lifetime, so each node only has to be set up once
        if (!watchedNodes.add(node)) {
            return;
        }

        if (node instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                watchGraph(c, callback);
            }

            p.getChildrenUnmodifiable().addListener((ListChangeListener<? super Node>) change -> {
                while (change.next()) {
                    if (change.wasAdded()) {
                        for (Node c : change.getAddedSubList()) {
                            watchGraph(c, callback);
                        }
                    }
                }
            });
        }
        callback.accept(node);
    }

    private static void checkPlatformThread() {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Not in Fx application thread");
        }
    }
}
