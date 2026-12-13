package io.xpipe.app.prefs;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.LeftSplitPaneComp;
import io.xpipe.app.comp.base.ListBoxViewComp;
import io.xpipe.app.comp.base.StackComp;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.util.BooleanScope;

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

public class AppPrefsComp extends SimpleRegionBuilder {

    private final Map<AppPrefsCategory, Node> categoryNodes = new HashMap<>();

    @Override
    protected Region createSimple() {
        var categories = AppPrefs.get().getCategories().stream()
                .filter(appPrefsCategory -> appPrefsCategory.show())
                .toList();
        var boxComp = new ListBoxViewComp<>(
                FXCollections.observableArrayList(categories),
                FXCollections.observableArrayList(categories),
                appPrefsCategory -> {
                    var r = appPrefsCategory.create().style("prefs-container").style(appPrefsCategory.getId());
                    return r;
                },
                true);
        boxComp.setFixScrollReset(true);
        boxComp.setVisibilityControl(true);
        boxComp.applyStructure(struc -> {
            struc.getContent().getStyleClass().add("prefs-box");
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

            Listeners.listenWeak(scrollPane, AppPrefs.get().getSelectedCategory(), (sp, val) -> {
                if (val == null) {
                    return;
                }

                PlatformThread.runLaterIfNeeded(() -> {
                    if (externalUpdate.get()) {
                        return;
                    }

                    BooleanScope.executeExclusive(externalUpdate, () -> {
                        // This value is off initially if we haven't opened the settings before
                        // Perhaps it's the layout that is not done yet?
                        var off = computeCategoryOffset((Region) sp.getContent(), sp, val);
                        sp.setVvalue(off);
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

    private Node findCategoryNode(Parent box, AppPrefsCategory val) {
        // This is called for every category on every scroll change, so avoid a full lookup each time
        var cached = categoryNodes.get(val);
        if (cached != null && cached.getScene() != null) {
            return cached;
        }

        var found = box.lookup("." + val.getId());
        if (found != null) {
            categoryNodes.put(val, found);
        } else {
            categoryNodes.remove(val);
        }
        return found;
    }

    private double computeCategoryOffset(Region box, ScrollPane scrollPane, AppPrefsCategory val) {
        var node = val != null ? findCategoryNode(box, val) : null;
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
