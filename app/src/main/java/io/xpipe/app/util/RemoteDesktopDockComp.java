package io.xpipe.app.util;

import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.IconButtonComp;
import io.xpipe.app.comp.base.LabelComp;
import io.xpipe.app.comp.base.PrettyImageHelper;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.PlatformThread;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.collections.ListChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ToolBar;
import javafx.scene.input.DataFormat;
import javafx.scene.input.DragEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.*;

import atlantafx.base.controls.Spacer;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RemoteDesktopDockComp extends SimpleRegionBuilder {

    // A data format can only be created once
    private static final DataFormat TAB_DRAG_DATA_FORMAT = new DataFormat("application/xpipe-remote-desktop-tab");

    @Override
    protected Region createSimple() {
        var w = RemoteDesktopWindow.get();
        var regionMap = new HashMap<RemoteDesktopDockEntry, Region>();
        w.getProcesses().addListener((ListChangeListener<RemoteDesktopDockEntry>) c -> {
            var current = new ArrayList<>(c.getList());
            PlatformThread.runLaterIfNeeded(() -> {
                regionMap.keySet().retainAll(current);
                current.forEach(e -> {
                    if (e.isInternal() && !regionMap.containsKey(e)) {
                        regionMap.put(
                                e,
                                e.getInternal().comp().style("internal-content").build());
                    }
                });
            });
        });

        var content = createContent(regionMap);
        var bar = createBar();
        var vbox = new VBox(bar, content);
        VBox.setVgrow(content, Priority.ALWAYS);
        vbox.getStyleClass().add("remote-desktop-dock");
        vbox.focusWithinProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                var target = vbox.getScene().getRoot().lookup(".button:hover");
                if (target == null
                        || (target.getProperties().get("entry") != null
                                && target.getProperties()
                                        .get("entry")
                                        .equals(w.getSelected().getValue()))) {
                    Platform.runLater(() -> {
                        w.focus();
                    });
                }
            }
        });

        content.focusWithinProperty().addListener((observable, oldValue, newValue) -> {
            if (!newValue
                    && w.getSelected().get() != null
                    && w.getSelected().get().isInternal()) {
                Platform.runLater(() -> {
                    content.requestFocus();
                });
            }
        });

        return vbox;
    }

    private void fillToolbar(
            RemoteDesktopWindow w,
            ToolBar bar,
            List<? extends RemoteDesktopDockEntry> list) {
        bar.getItems().forEach(node -> node.getProperties().clear());
        bar.getItems().clear();
        for (var entry : list) {
            var entryRef = new WeakReference<>(entry);
            var icon = entry.getIcon();
            var label = new LabelComp(
                            entry.getName(),
                            new LabelGraphic.NodeGraphic(() -> PrettyImageHelper.ofFixedSizeSquare(icon, 16)
                                    .build()))
                    .build();
            label.setAlignment(Pos.CENTER_LEFT);
            label.setGraphicTextGap(6);

            var close = new IconButtonComp("mdi2c-close", () -> {
                        var v = entryRef.get();
                        if (v != null) {
                            ThreadHelper.runAsync(() -> {
                                w.close(v, true);
                            });
                        }
                    })
                    .style("close-button")
                    .describe(d -> d.nameKey("close"))
                    .build();
            AppFontSizes.xs(close);

            var hbox = new HBox(label, new Spacer(), close);
            hbox.setSpacing(4);
            hbox.setAlignment(Pos.CENTER_LEFT);

            var b = new Button(null, hbox);
            if (entry.getColor() != null) {
                b.getStyleClass().add(entry.getColor().getId());
            }
            b.getStyleClass().add("color-box");
            b.getStyleClass().add("tab-button");
            b.getProperties().put("entry", entry);
            b.setOnAction(event -> {
                var v = entryRef.get();
                if (v != null) {
                    w.select(v);
                }
                event.consume();
            });
            setupReorder(w, bar, b, entryRef);
            bar.getItems().add(b);
        }

        var spacer = new Spacer();
        setupEndDrop(w, bar, spacer);
        bar.getItems().add(spacer);

        var buttons = new HBox();
        buttons.setFillHeight(true);
        buttons.getStyleClass().add("control-buttons");
        buttons.setSpacing(6);
        bar.getItems().add(buttons);

        var detachButton = new ButtonComp(
                AppI18n.observable("detachTab"), new LabelGraphic.IconGraphic("mdi2o-open-in-new"), () -> {
                    w.detach();
                });
        detachButton.visible(Bindings.createBooleanBinding(
                () -> {
                    var selected = w.getSelected().getValue();
                    return selected != null
                            && selected.isExternal()
                            && selected.getProcess().supportsDetach();
                },
                w.getSelected()));
        buttons.getChildren().add(detachButton.build());

        var fullScreenButton = new ButtonComp(
                AppI18n.observable("fullScreen"), new LabelGraphic.IconGraphic("mdi2f-fullscreen"), () -> {
                    var selected = w.getSelected().getValue();
                    if (selected != null && selected.isExternal()) {
                        selected.getProcess().enterFullScreen();
                    }
                });
        fullScreenButton.visible(Bindings.createBooleanBinding(
                () -> {
                    var selected = w.getSelected().getValue();
                    return selected != null
                            && selected.isExternal()
                            && selected.getProcess().supportsFullScreen();
                },
                w.getSelected()));
        buttons.getChildren().add(fullScreenButton.build());

        var restartButton = new ButtonComp(
                AppI18n.observable("reconnect"), new LabelGraphic.IconGraphic("mdi2r-restart"), () -> {
                    w.reconnect();
                });
        restartButton.visible(w.getSelected().isNotNull());
        buttons.getChildren().add(restartButton.build());
    }

    private void setupReorder(
            RemoteDesktopWindow w, ToolBar bar, Button b, WeakReference<RemoteDesktopDockEntry> entryRef) {
        b.setOnDragDetected(event -> {
            if (event.getButton() != MouseButton.PRIMARY) {
                return;
            }

            var db = b.startDragAndDrop(TransferMode.MOVE);
            db.setContent(Map.of(TAB_DRAG_DATA_FORMAT, "dummy"));
            db.setDragView(b.snapshot(null, null), event.getX(), event.getY());
            event.consume();
        });

        b.setOnDragOver(event -> {
            var source = getDraggedEntry(bar, event);
            if (source == null || source.equals(entryRef.get())) {
                return;
            }

            event.acceptTransferModes(TransferMode.MOVE);
            var after = event.getX() > b.getWidth() / 2;
            b.pseudoClassStateChanged(PseudoClass.getPseudoClass("drop-before"), !after);
            b.pseudoClassStateChanged(PseudoClass.getPseudoClass("drop-after"), after);
            event.consume();
        });

        b.setOnDragExited(event -> {
            b.pseudoClassStateChanged(PseudoClass.getPseudoClass("drop-before"), false);
            b.pseudoClassStateChanged(PseudoClass.getPseudoClass("drop-after"), false);
        });

        b.setOnDragDropped(event -> {
            var source = getDraggedEntry(bar, event);
            var target = entryRef.get();
            if (source == null || target == null) {
                return;
            }

            w.move(source, target, event.getX() > b.getWidth() / 2);
            event.setDropCompleted(true);
            event.consume();
        });
    }

    private void setupEndDrop(RemoteDesktopWindow w, ToolBar bar, Region spacer) {
        // The spacer has no background, so it would only receive drag events over its children otherwise
        spacer.setPickOnBounds(true);
        spacer.setMaxHeight(Double.MAX_VALUE);

        spacer.setOnDragOver(event -> {
            var source = getDraggedEntry(bar, event);
            var last = getLastTab(bar);
            if (source == null || last == null || source.equals(last.getProperties().get("entry"))) {
                return;
            }

            event.acceptTransferModes(TransferMode.MOVE);
            last.pseudoClassStateChanged(PseudoClass.getPseudoClass("drop-after"), true);
            event.consume();
        });

        spacer.setOnDragExited(event -> {
            var last = getLastTab(bar);
            if (last != null) {
                last.pseudoClassStateChanged(PseudoClass.getPseudoClass("drop-after"), false);
            }
        });

        spacer.setOnDragDropped(event -> {
            var source = getDraggedEntry(bar, event);
            if (source == null) {
                return;
            }

            w.moveToEnd(source);
            event.setDropCompleted(true);
            event.consume();
        });
    }

    private Node getLastTab(ToolBar bar) {
        return bar.getItems().reversed().stream()
                .filter(node -> node.getProperties().get("entry") != null)
                .findFirst()
                .orElse(null);
    }

    private RemoteDesktopDockEntry getDraggedEntry(ToolBar bar, DragEvent event) {
        if (event.getGestureSource() instanceof Button source && bar.getItems().contains(source)) {
            return (RemoteDesktopDockEntry) source.getProperties().get("entry");
        }
        return null;
    }

    private void updateSelection(ToolBar bar, RemoteDesktopDockEntry entry) {
        for (Node item : bar.getItems()) {
            if (item.getProperties().get("entry") != null) {
                if (item.getProperties().get("entry").equals(entry)) {
                    item.pseudoClassStateChanged(PseudoClass.getPseudoClass("selected"), true);
                } else {
                    item.pseudoClassStateChanged(PseudoClass.getPseudoClass("selected"), false);
                }
            }
        }
    }

    private Region createBar() {
        var w = RemoteDesktopWindow.get();
        var bar = new ToolBar();

        fillToolbar(w, bar, w.getProcesses());
        w.getProcesses().addListener((ListChangeListener<? super RemoteDesktopDockEntry>) c -> {
            var current = new ArrayList<>(c.getList());
            PlatformThread.runLaterIfNeeded(() -> {
                fillToolbar(w, bar, current);
                updateSelection(bar, w.getSelected().get());
            });
        });

        updateSelection(bar, w.getSelected().getValue());
        w.getSelected().addListener((observable, oldValue, newValue) -> {
            PlatformThread.runLaterIfNeeded(() -> {
                updateSelection(bar, newValue);
            });
        });

        return bar;
    }

    private Region createContent(Map<RemoteDesktopDockEntry, Region> map) {
        var w = RemoteDesktopWindow.get();

        var stack = new StackPane();

        if (w.supportsDocking()) {
            var dock = new WindowDockComp<>(w.getModel());
            dock.style("dock");
            stack.getChildren().add(dock.build());
        } else {
            var r = new Region();
            r.getStyleClass().add("dock");
            stack.getChildren().add(r);
        }

        w.getSelected().subscribe(entry -> {
            PlatformThread.runLaterIfNeeded(() -> {
                if (stack.getChildren().size() > 1) {
                    stack.getChildren().removeLast();
                }

                if (entry != null && entry.isInternal()) {
                    Region r = map.get(entry);
                    if (r != null) {
                        stack.getChildren().add(r);
                        r.requestFocus();
                    }
                }
            });
        });

        stack.focusedProperty().subscribe(focus -> {
            if (focus && stack.getChildren().size() > 1) {
                stack.getChildren().getLast().requestFocus();
            }
        });

        return stack;
    }
}
