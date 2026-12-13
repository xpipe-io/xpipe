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
import javafx.collections.ListChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.*;

import atlantafx.base.controls.Spacer;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RemoteDesktopDockComp extends SimpleRegionBuilder {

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
            bar.getItems().add(b);
        }

        bar.getItems().add(new Spacer());

        var buttons = new HBox();
        buttons.setFillHeight(true);
        buttons.getStyleClass().add("control-buttons");
        buttons.setSpacing(6);
        bar.getItems().add(buttons);

        var restartButton = new ButtonComp(
                AppI18n.observable("reconnect"), new LabelGraphic.IconGraphic("mdi2r-restart"), () -> {
                    w.reconnect();
                });
        restartButton.visible(w.getSelected().isNotNull());
        buttons.getChildren().add(restartButton.build());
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
