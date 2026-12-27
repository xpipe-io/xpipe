package io.xpipe.app.hub.section;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.IconButtonComp;
import io.xpipe.app.comp.base.ListBoxViewComp;
import io.xpipe.app.hub.entry.StoreQuickAccessButtonComp;
import io.xpipe.app.hub.list.StoreSectionDrag;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStoreColor;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.value.ObservableBooleanValue;
import javafx.css.PseudoClass;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public abstract class StoreSectionBaseComp extends RegionBuilder<VBox> {

    private static final PseudoClass EXPANDED = PseudoClass.getPseudoClass("expanded");
    private static final PseudoClass ROOT = PseudoClass.getPseudoClass("root");
    private static final PseudoClass TOP = PseudoClass.getPseudoClass("top");
    private static final PseudoClass SUB = PseudoClass.getPseudoClass("sub");
    private static final PseudoClass ODD = PseudoClass.getPseudoClass("odd-depth");
    private static final PseudoClass EVEN = PseudoClass.getPseudoClass("even-depth");

    protected final StoreSection section;

    public StoreSectionBaseComp(StoreSection section) {
        this.section = section;
    }

    protected ObservableBooleanValue effectiveExpanded(ObservableBooleanValue expanded) {
        return section.getWrapper() != null
                ? Bindings.createBooleanBinding(
                        () -> {
                            return expanded.get()
                                    && section.getShownChildren().getList().size() > 0;
                        },
                        expanded,
                        section.getShownChildren().getList())
                : new ReadOnlyBooleanWrapper(true);
    }

    protected void addPseudoClassListeners(VBox vbox, ObservableBooleanValue expanded) {
        // Only sub sections are styled by this state, and any state change restyles all nodes of a section
        if (section.getDepth() > 1) {
            var observable = effectiveExpanded(expanded);
            BindingsHelper.preserve(vbox, observable);
            observable.subscribe(val -> {
                vbox.pseudoClassStateChanged(EXPANDED, val);
            });
        }

        vbox.pseudoClassStateChanged(EVEN, section.getDepth() % 2 == 0);
        vbox.pseudoClassStateChanged(ODD, section.getDepth() % 2 != 0);
        vbox.pseudoClassStateChanged(ROOT, section.getDepth() == 0);
        vbox.pseudoClassStateChanged(SUB, section.getDepth() > 1);
        vbox.pseudoClassStateChanged(TOP, section.getDepth() == 1);

        if (section.getWrapper() != null) {
            if (section.getDepth() == 1) {
                Listeners.attachWithScene(vbox, section.getWrapper().getColor(), val -> {
                    var newList = new ArrayList<>(vbox.getStyleClass());
                    newList.removeIf(s -> Arrays.stream(DataStoreColor.values())
                            .anyMatch(dataStoreColor -> dataStoreColor.getId().equals(s)));
                    newList.remove("gray");
                    newList.add("color-box");
                    if (val != null) {
                        newList.add(val.getId());
                    } else if (useGrayColorBox()) {
                        newList.add("gray");
                    }
                    vbox.getStyleClass().setAll(newList);
                });
            }

            Listeners.attachWithScene(vbox, section.getWrapper().getAccessScopeRestricted(), val -> {
                vbox.pseudoClassStateChanged(PseudoClass.getPseudoClass("per-user"), val);
            });

            Listeners.attachWithScene(vbox, section.getWrapper().getTemplate(), val -> {
                vbox.pseudoClassStateChanged(PseudoClass.getPseudoClass("template"), val);
            });
        }
    }

    protected abstract boolean useGrayColorBox();

    protected void addVisibilityListeners(VBox root, Pane pane, Supplier<HBox> hbox) {
        AtomicReference<HBox> built = new AtomicReference<>();
        Runnable update = () -> {
            var visible = root.isVisible();

            // Ignore any changes before this was added to the scene
            if (root.getScene() == null) {
                return;
            }

            if (visible) {
                if (built.get() == null) {
                    var content = hbox.get();
                    // Only supported by our JavaFX build, avoids matching all styles again when added back
                    // The content is always added to the same pane and ancestor style class changes don't affect it
                    content.getProperties().put("javafx.css.keepStylesOnReattach", true);
                    built.set(content);
                }

                pane.getChildren().setAll(built.get());
            } else {
                pane.getChildren().clear();
            }
        };

        Runnable show = () -> {
            update.run();
            // The list changes the visibility after the layout pass.
            // The content is only part of the same frame if it is styled and laid out here
            if (root.getScene() != null && root.isVisible() && built.get() != null) {
                built.get().applyCss();
                pane.layout();
            }
        };

        root.visibleProperty().subscribe((newValue) -> {
            if (root.getScene() == null) {
                return;
            }

            if (!newValue) {
                Platform.runLater(update);
                return;
            }

            if (built.get() != null) {
                show.run();
            } else {
                StoreSectionBuildQueue.get().run(show);
            }
        });

        root.sceneProperty().subscribe(newValue -> {
            if (newValue == null) {
                return;
            }

            Platform.runLater(update);
        });
    }

    protected ListBoxViewComp<StoreSection> createChildrenList(
            Function<StoreSection, BaseRegionBuilder<?, ?>> function, ObservableBooleanValue hide) {
        var content = new ListBoxViewComp<>(
                section.getShownChildren().getList(),
                section.getAllChildren().getList(),
                function,
                section.getWrapper() == null);
        content.setVisibilityControl(true);
        content.setFixScrollReset(true);
        content.minHeight(0);
        content.hgrow();
        content.style("children-content");
        content.hide(hide);
        content.apply(struc -> struc.setFocusTraversable(false));
        return content;
    }

    protected RegionBuilder<Region> createTopDragIndicator() {
        return RegionBuilder.of(() -> {
            var top = new Region();
            top.getStyleClass().add("drag-indicator");
            Listeners.attachWithScene(top, StoreViewState.get().getSectionDragOperation(), storeSectionDrag -> {
                var active = storeSectionDrag != null
                        && storeSectionDrag
                                .getTarget()
                                .getSectionTarget()
                                .map(s -> s.equals(section))
                                .orElse(false);
                var topActive = active && storeSectionDrag.getTarget().getOrder() == StoreSectionDrag.Order.BEFORE;
                top.setVisible(topActive);
            });

            Listeners.attachWithScene(top, AppPrefs.get().condenseConnectionDisplay(), dense -> {
                top.pseudoClassStateChanged(PseudoClass.getPseudoClass("dense"), dense || section.getDepth() != 1);
            });

            return top;
        });
    }

    protected RegionBuilder<Region> createBottomDragIndicator() {
        return RegionBuilder.of(() -> {
            var bottom = new Region();
            bottom.getStyleClass().add("drag-indicator");
            Listeners.attachWithScene(bottom, StoreViewState.get().getSectionDragOperation(), storeSectionDrag -> {
                var active = storeSectionDrag != null
                        && storeSectionDrag
                                .getTarget()
                                .getSectionTarget()
                                .map(s -> s.equals(section))
                                .orElse(false);
                var bottomActive = active && storeSectionDrag.getTarget().getOrder() == StoreSectionDrag.Order.AFTER;
                bottom.setVisible(bottomActive);
            });

            Listeners.attachWithScene(bottom, AppPrefs.get().condenseConnectionDisplay(), dense -> {
                bottom.pseudoClassStateChanged(PseudoClass.getPseudoClass("dense"), dense || section.getDepth() != 1);
            });

            return bottom;
        });
    }

    protected RegionBuilder<Button> createExpandButton(Runnable action, int width, ObservableBooleanValue expanded) {
        var icon = Bindings.createObjectBinding(
                () -> new LabelGraphic.IconGraphic(
                        expanded.get() && section.getShownChildren().getList().size() > 0
                                ? "mdal-keyboard_arrow_down"
                                : "mdal-keyboard_arrow_right"),
                expanded,
                section.getShownChildren().getList());
        var expandButton = new IconButtonComp(icon, action);
        expandButton
                .minWidth(width)
                .prefWidth(width)
                .describe(d -> d.nameKey("expand"))
                .disable(Bindings.size(section.getShownChildren().getList()).isEqualTo(0))
                .style("expand-button")
                .maxHeight(100);
        return expandButton;
    }

    protected RegionBuilder<Button> createQuickAccessButton(int width, Consumer<StoreSection> r) {
        var quickAccessButton = new StoreQuickAccessButtonComp(section, r)
                .style("quick-access-button")
                .minWidth(width)
                .prefWidth(width)
                .maxHeight(100)
                .describe(d -> d.nameKey("quickAccess"));
        return quickAccessButton;
    }
}
