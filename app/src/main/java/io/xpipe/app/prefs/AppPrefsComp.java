package io.xpipe.app.prefs;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.LeftSplitPaneComp;
import io.xpipe.app.comp.base.ListBoxViewComp;
import io.xpipe.app.comp.base.StackComp;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.util.BooleanScope;

import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.*;

import net.synedra.validatorfx.GraphicDecorationStackPane;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

public class AppPrefsComp extends SimpleRegionBuilder {

    private final Map<AppPrefsCategory, Node> categoryNodes = new HashMap<>();

    @Override
    protected Region createSimple() {
        var categories = AppPrefs.get().getCategories().stream()
                .filter(appPrefsCategory -> appPrefsCategory.show())
                .toList();
        var scrollPaneRef = new AtomicReference<ScrollPane>();
        var boxComp = new ListBoxViewComp<>(
                FXCollections.observableArrayList(categories),
                FXCollections.observableArrayList(categories),
                appPrefsCategory -> createCategoryHolder(appPrefsCategory, scrollPaneRef),
                true);
        boxComp.setFixScrollReset(true);
        boxComp.setVisibilityControl(true);
        boxComp.applyStructure(struc -> {
            struc.getContent().getStyleClass().add("prefs-box");
            scrollPaneRef.set(struc.getScrollPane());
        });
        boxComp.maxWidth(1050);
        var externalUpdate = new SimpleBooleanProperty();

        boxComp.applyStructure(struc -> {
            var scrollPane = struc.getScrollPane();
            scrollPane.vvalueProperty().addListener((observable, oldValue, newValue) -> {
                if (externalUpdate.get()) {
                    return;
                }

                BooleanScope.executeExclusive(externalUpdate, () -> {
                    var offset = newValue.doubleValue();
                    if (offset == 1.0) {
                        AppPrefs.get().getSelectedCategory().setValue(categories.getLast());
                        return;
                    }

                    for (int i = categories.size() - 1; i >= 0; i--) {
                        var category = categories.get(i);
                        var min = computeCategoryOffset((Region) scrollPane.getContent(), scrollPane, category);
                        if (offset + (100.0 / ((Region) scrollPane.getContent()).getHeight()) > min) {
                            AppPrefs.get().getSelectedCategory().setValue(category);
                            return;
                        }
                    }
                });
            });

            Listeners.attachWithScene(scrollPane, AppPrefs.get().getSelectedCategory(), val -> {
                if (val == null) {
                    return;
                }

                PlatformThread.runLaterIfNeeded(() -> {
                    if (externalUpdate.get()) {
                        return;
                    }

                    BooleanScope.executeExclusive(externalUpdate, () -> {
                        // Build the categories around the target first, as estimated heights lead to a wrong position
                        var target = categoryNodes.get(val);
                        if (target != null && target.getScene() != null) {
                            for (var category : categories) {
                                var node = categoryNodes.get(category);
                                var distance = node.getBoundsInParent().getMinY()
                                        - target.getBoundsInParent().getMinY();
                                if (Math.abs(distance) < scrollPane.getHeight() * 1.5) {
                                    node.setVisible(true);
                                }
                            }
                        }

                        // This value is off initially if we haven't opened the settings before
                        // Perhaps it's the layout that is not done yet?
                        var off = computeCategoryOffset((Region) scrollPane.getContent(), scrollPane, val);
                        scrollPane.setVvalue(off);
                    });
                });
            });
        });

        var sidebar = new AppPrefsSidebarComp();
        var sidebarWrapper = new StackComp(List.of(sidebar));
        sidebarWrapper.padding(new Insets(4, 0, 4, 4));
        sidebarWrapper.minWidth(265);
        sidebarWrapper.maxWidth(265);

        var split = new LeftSplitPaneComp(
                sidebarWrapper,
                RegionBuilder.of(() -> {
                            var pane = new GraphicDecorationStackPane();
                            pane.getChildren().add(boxComp.build());
                            return pane;
                        })
                        .padding(new Insets(4, 0, 0, 0)));
        split.withInitialWidth(265);
        split.style("prefs");
        // Sidebar and the max content width, so the sidebar stays next to the centered content
        split.maxWidth(265 + 1050);
        return new StackComp(List.of(split)).build();
    }

    // The content of a category is only built and part of the scene while the category is in view
    private RegionBuilder<StackPane> createCategoryHolder(
            AppPrefsCategory category, AtomicReference<ScrollPane> scrollPaneRef) {
        return RegionBuilder.of(() -> {
            var holder = new StackPane();
            categoryNodes.put(category, holder);
            // An estimate until the content is built for the first time
            holder.setMinHeight(600);
            holder.setPrefHeight(600);
            holder.setMaxHeight(600);

            var content = new AtomicReference<Region>();
            holder.visibleProperty().subscribe(visible -> {
                if (holder.getScene() == null) {
                    return;
                }

                if (!visible) {
                    Platform.runLater(() -> {
                        if (holder.isVisible() || holder.getChildren().isEmpty()) {
                            return;
                        }

                        // Keep the size, so that nothing moves when the content is removed
                        var height = holder.getHeight();
                        holder.setMinHeight(height);
                        holder.setPrefHeight(height);
                        holder.setMaxHeight(height);
                        holder.getChildren().clear();
                    });
                    return;
                }

                if (!holder.getChildren().isEmpty()) {
                    return;
                }

                if (content.get() == null) {
                    var built = category.create()
                            .style("prefs-container")
                            .style(category.getId())
                            .build();
                    // Only supported by our JavaFX build, avoids matching all styles again when added back
                    built.getProperties().put("javafx.css.keepStylesOnReattach", true);
                    content.set(built);
                }

                var scrollPane = scrollPaneRef.get();
                var box = (Region) scrollPane.getContent();
                var viewportHeight = scrollPane.getViewportBounds().getHeight();
                var viewportTop = scrollPane.getVvalue() * Math.max(0.0, box.getHeight() - viewportHeight);
                var above = holder.getBoundsInParent().getMaxY() <= viewportTop + 1.0;
                var oldHeight = holder.getHeight();

                holder.getChildren().setAll(content.get());
                holder.setMinHeight(Region.USE_COMPUTED_SIZE);
                holder.setPrefHeight(Region.USE_COMPUTED_SIZE);
                holder.setMaxHeight(Region.USE_COMPUTED_SIZE);

                // The list changes the visibility after the layout pass.
                // The content is only part of the same frame if it is styled and laid out here
                content.get().applyCss();
                scrollPane.layout();

                // The scroll pane keeps its position when the content below changes its size.
                // For a category above, the size difference has to be added to not move what is shown
                var range = box.getHeight() - viewportHeight;
                if (above && range > 0.0) {
                    var offset = scrollPane.getVvalue() * range + (holder.getHeight() - oldHeight);
                    scrollPane.setVvalue(Math.clamp(offset / range, 0.0, 1.0));
                }
            });
            return holder;
        });
    }

    private double computeCategoryOffset(Region box, ScrollPane scrollPane, AppPrefsCategory val) {
        var node = val != null ? categoryNodes.get(val) : null;
        if (node != null && scrollPane.getHeight() > 0.0) {
            var minY = node.getBoundsInParent().getMinY();
            if (minY <= 40.0) {
                minY = 0.0;
            }
            var s = Math.min(box.getHeight(), minY > 0.0 ? minY + 20 : 0.0) / box.getHeight();
            var off = (scrollPane.getHeight() * s * 1.02) / box.getHeight();
            return s + off;
        } else {
            return 0;
        }
    }
}
