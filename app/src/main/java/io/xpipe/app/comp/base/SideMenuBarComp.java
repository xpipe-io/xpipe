package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.platform.AccessibilityHelper;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.SidebarLocation;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.update.UpdateAvailableDialog;
import io.xpipe.app.update.UpdateHandler;
import io.xpipe.app.util.Hyperlinks;
import io.xpipe.app.util.ThreadHelper;

import javafx.animation.Animation;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.layout.*;
import javafx.util.Duration;

import lombok.AllArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

@AllArgsConstructor
public class SideMenuBarComp extends RegionBuilder<VBox> {

    private final Property<AppLayoutModel.Entry> value;
    private final List<AppLayoutModel.Entry> entries;
    private final ObservableList<AppLayoutModel.QueueEntry> queueEntries;

    @Override
    public VBox createSimple() {
        var vbox = new VBox();
        vbox.setFillWidth(true);

        for (AppLayoutModel.Entry e : entries) {
            var b = new IconButtonComp(e.icon(), () -> {
                // Don't allow switching prior to startup
                if (AppOperationMode.isInStartup() || AppOperationMode.isInShutdown()) {
                    return;
                }

                if (e.action() != null) {
                    e.action().run();
                }

                if (e.comp() != null) {
                    value.setValue(e);
                }
            });

            var stack = createStyle(e, b, false);
            var shortcut = e.combination();
            if (shortcut != null) {
                stack.apply(struc -> struc.getProperties().put("shortcut", shortcut));
            }
            b.describe(d -> {
                d.name(e.name());
                if (shortcut != null) {
                    d.shortcut(shortcut);
                }
            });
            vbox.getChildren().add(stack.build());
        }

        {
            var b = new IconButtonComp("mdi2u-update", () -> {
                ThreadHelper.runFailableAsync(() -> {
                    var r = UpdateAvailableDialog.showIfNeeded(false);
                    if (!r) {
                        AppPrefs.get().selectCategory("about");
                        UpdateHandler uh = AppDistributionType.get().getUpdateHandler();
                        uh.prepareUpdate();
                    }
                });
            });
            b.describe(d -> d.nameKey("updateAvailableTooltip"));
            var stack = createStyle(null, b, false);
            var h = AppDistributionType.get().getUpdateHandler();
            stack.hide(Bindings.createBooleanBinding(
                    () -> {
                        return h.getPreparedUpdate().getValue() == null;
                    },
                    h.getPreparedUpdate(),
                    h.getBusy()));
            vbox.getChildren().add(stack.build());
        }

        if (!AppProperties.get().isStaging()) {
            var b = new IconButtonComp("mdoal-insights", () -> Hyperlinks.open(Hyperlinks.GITHUB_PTB));
            b.describe(d -> d.nameKey("ptbAvailableTooltip"));
            var stack = createStyle(null, b, false);
            stack.hide(AppLayoutModel.get().getPtbAvailable().not());
            vbox.getChildren().add(stack.build());
        }

        var filler = new Button();
        filler.setDisable(true);
        filler.setMaxHeight(3000);
        vbox.getChildren().add(filler);
        VBox.setVgrow(filler, Priority.ALWAYS);
        vbox.getStyleClass().add("sidebar-comp");

        var topQueueButtons = new VBox();
        var bottomQueueButtons = new VBox();

        Consumer<List<? extends AppLayoutModel.QueueEntry>> update = (List<? extends AppLayoutModel.QueueEntry> l) -> {
            topQueueButtons.getChildren().clear();
            bottomQueueButtons.getChildren().clear();
            for (int i = l.size() - 1; i >= 0; i--) {
                var item = l.get(i);
                var b = new IconButtonComp(item.getIcon(), null);
                b.describe(d -> d.name(item.getName()));
                b.apply(struc -> {
                    struc.setOnAction(e -> {
                        struc.setDisable(true);
                        try {
                            item.execute();
                        } finally {
                            struc.setDisable(false);
                        }
                        e.consume();
                    });
                });
                var stack = createStyle(null, b, !item.isTop());
                (item.isTop() ? topQueueButtons : bottomQueueButtons)
                        .getChildren()
                        .add(stack.build());
            }
        };

        update.accept(queueEntries);
        queueEntries.addListener((ListChangeListener<? super AppLayoutModel.QueueEntry>) c -> {
            var l = new ArrayList<>(c.getList());
            PlatformThread.runLaterIfNeeded(() -> {
                update.accept(l);
            });
        });
        vbox.getChildren().addFirst(topQueueButtons);
        vbox.getChildren().add(bottomQueueButtons);
        vbox.setMinHeight(0);
        vbox.setPrefHeight(0);

        return vbox;
    }

    private void pulseWhileBusy(Region stack, Region indicator, AppLayoutModel.Entry e) {
        var busy = PseudoClass.getPseudoClass("busy");

        // Limit the frame rate as this can run for a long time, e.g. for file transfers
        var timeline = new Timeline(
                20,
                new KeyFrame(Duration.ZERO, new KeyValue(indicator.opacityProperty(), 0.0)),
                new KeyFrame(
                        Duration.millis(800), new KeyValue(indicator.opacityProperty(), 1.0, Interpolator.EASE_BOTH)));
        timeline.setAutoReverse(true);
        timeline.setCycleCount(Animation.INDEFINITE);

        Runnable update = () -> {
            // A running animation is referenced by the toolkit and would retain the indicator
            var pulse = stack.getScene() != null && e.busy().getValue() && !Objects.equals(value.getValue(), e);
            stack.pseudoClassStateChanged(busy, pulse);
            if (pulse && !AccessibilityHelper.isReducedMotion()) {
                if (timeline.getStatus() != Animation.Status.RUNNING) {
                    // The first frame is only applied with a delay, so prevent a short flash
                    indicator.setOpacity(0.0);
                    timeline.play();
                }
            } else {
                timeline.stop();
                indicator.setOpacity(1.0);
            }
        };
        Listeners.attachWithScene(stack, e.busy(), ignored -> PlatformThread.runLaterIfNeeded(update));
        Listeners.attachWithScene(stack, value, ignored -> PlatformThread.runLaterIfNeeded(update));
        stack.sceneProperty().subscribe(ignored -> update.run());
    }

    private BaseRegionBuilder<?, ?> createStyle(AppLayoutModel.Entry e, IconButtonComp b, boolean highlight) {
        var selected = PseudoClass.getPseudoClass("selected");

        b.apply(struc -> {
            AppFontSizes.lg(struc);
            struc.setAlignment(Pos.CENTER);

            struc.pseudoClassStateChanged(selected, Objects.equals(value.getValue(), e));
            if (e == null) {
                return;
            }

            Listeners.listenWeak(struc, value, (s, n) -> {
                PlatformThread.runLaterIfNeeded(() -> {
                    s.pseudoClassStateChanged(selected, Objects.equals(n, e));
                });
            });
        });

        var indicator = RegionBuilder.empty().style("indicator");
        var stack = new StackComp(List.of(indicator, b)).apply(struc -> struc.alignmentProperty().bind(Bindings.createObjectBinding(() -> {
            return AppPrefs.get().sidebarLocation().getValue() == SidebarLocation.RIGHT ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT;
        }, AppPrefs.get().sidebarLocation())));
        stack.apply(struc -> {
            var indicatorRegion = (Region) struc.getChildren().getFirst();
            var buttonRegion = (Region) struc.getChildren().get(1);
            indicatorRegion.setMaxWidth(7);
            indicatorRegion.prefHeightProperty().bind(buttonRegion.heightProperty());
            if (e == null) {
                struc.pseudoClassStateChanged(selected, value.getValue() == null || highlight);
                return;
            }

            Listeners.subscribeWeak(struc, value, (s, entry) -> {
                s.pseudoClassStateChanged(selected, entry == e || highlight);
            });

            if (e.busy() != null) {
                pulseWhileBusy(struc, indicatorRegion, e);
            }
        });
        stack.style("sidebar-button");
        return stack;
    }
}
