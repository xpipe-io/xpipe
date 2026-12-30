package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.AccessibilityHelper;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.Check;
import io.xpipe.app.platform.JfxHelper;
import io.xpipe.app.platform.Validator;
import io.xpipe.app.util.Hyperlinks;

import javafx.application.Platform;
import javafx.beans.Observable;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.value.ObservableValue;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.AccessibleAttribute;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.*;
import javafx.util.Duration;

import atlantafx.base.controls.Spacer;
import atlantafx.base.theme.Styles;
import lombok.Getter;
import org.int4.fx.builders.common.AbstractRegionBuilder;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Getter
public class OptionsComp extends RegionBuilder<VBox> {

    private final List<Entry> entries;
    // Stored on the content region so that nested options can be resolved to their label
    private static final String NAME_LABEL_KEY = "optionsNameLabel";
    private static final PseudoClass SEPARATED = PseudoClass.getPseudoClass("separated");

    private final List<Check> checks;

    public OptionsComp(List<Entry> entries, List<Check> checks) {
        this.entries = entries;
        this.checks = checks;
    }

    @Override
    public VBox createSimple() {
        VBox pane = new VBox();
        pane.getStyleClass().add("options-comp");

        var nameRegions = new ArrayList<Region>();
        var compRegions = new ArrayList<Region>();

        Region firstComp = null;
        for (var entry : getEntries()) {
            Region compRegion = entry.comp() != null ? entry.comp().build() : new Region();
            compRegions.add(compRegion);

            if (firstComp == null) {
                compRegion.getStyleClass().add("first");
                firstComp = compRegion;
            }

            var showVertical = (entry.name() != null
                    && (entry.description() != null || entry.comp() instanceof SimpleTitledPaneComp));
            if (showVertical) {
                var line = new VBox();
                line.getStyleClass().add("entry");
                line.prefWidthProperty().bind(pane.widthProperty());

                var name = new CachedHeightLabel();
                name.setWrapText(true);
                name.getStyleClass().add("name");
                name.textProperty().bind(entry.name());
                name.setMinHeight(Region.USE_PREF_SIZE);
                name.setAlignment(Pos.CENTER_LEFT);
                VBox.setVgrow(line, VBox.getVgrow(compRegion));
                line.spacingProperty()
                        .bind(Bindings.createDoubleBinding(
                                () -> {
                                    return name.isManaged() ? 2.0 : 0.0;
                                },
                                name.managedProperty()));
                line.visibleProperty().bind(compRegion.visibleProperty());
                line.managedProperty().bind(compRegion.managedProperty());
                VBox.setMargin(name, new Insets(0, 0, 0, 1));

                if (entry.description() != null) {
                    var description = new CachedHeightLabel();
                    description.setWrapText(true);
                    description.getStyleClass().add("description");
                    AppFontSizes.sm(description);
                    description.textProperty().bind(entry.description());
                    description.setAlignment(Pos.CENTER_LEFT);
                    description.setMinHeight(Region.USE_PREF_SIZE);

                    var vbox = new VBox();
                    vbox.getChildren().add(name);
                    vbox.spacingProperty()
                            .bind(Bindings.createDoubleBinding(
                                    () -> {
                                        return name.isManaged() ? 2.0 : 0.0;
                                    },
                                    name.managedProperty()));

                    linkLabel(name, vbox, entry.description(), compRegion);
                    vbox.setAccessibleRole(AccessibleRole.TEXT);
                    var joined = Bindings.createStringBinding(
                            () -> {
                                return entry.name.getValue() + "\n\n"
                                        + entry.description().getValue();
                            },
                            entry.name(),
                            entry.description());
                    vbox.accessibleTextProperty().bind(joined);

                    if (entry.documentationLink() != null) {
                        var fi = new FontIcon("mdi2b-book-open-variant");
                        fi.getStyleClass().add("graphic");
                        var link = new Button("?", fi);
                        link.setMinWidth(Region.USE_PREF_SIZE);
                        link.getStyleClass().add(Styles.BUTTON_OUTLINED);
                        link.getStyleClass().add(Styles.ACCENT);
                        link.getStyleClass().add("long-description");
                        link.accessibleTextProperty()
                                .bind(Bindings.createStringBinding(
                                        () -> {
                                            return AppI18n.get(
                                                    "helpButton", entry.name().getValue());
                                        },
                                        AppI18n.activeLanguage(),
                                        entry.name()));
                        AppFontSizes.xl(link);
                        link.setOnAction(e -> {
                            Hyperlinks.open(entry.documentationLink());
                            e.consume();
                        });

                        var tt = TooltipHelper.create(new ReadOnlyStringWrapper(entry.documentationLink()));
                        tt.setShowDelay(Duration.millis(1));
                        Tooltip.install(link, tt);

                        var descriptionBox = new HBox(description, new Spacer(Orientation.HORIZONTAL), link);
                        descriptionBox.getStyleClass().add("description-box");
                        descriptionBox.setSpacing(5);
                        HBox.setHgrow(descriptionBox, Priority.ALWAYS);
                        descriptionBox.setAlignment(Pos.TOP_LEFT);
                        vbox.getChildren().add(descriptionBox);
                        VBox.setMargin(descriptionBox, new Insets(0, 0, 0, 1));
                    } else {
                        var descriptionBox = new HBox(description);
                        descriptionBox.getStyleClass().add("description-box");
                        vbox.getChildren().add(descriptionBox);
                        vbox.getChildren().add(new Spacer(2, Orientation.VERTICAL));
                        VBox.setMargin(descriptionBox, new Insets(0, 0, 0, 1));
                    }

                    line.getChildren().add(vbox);
                    compRegion.getProperties().put(NAME_LABEL_KEY, vbox);
                } else {
                    line.getChildren().add(name);
                    compRegion.getProperties().put(NAME_LABEL_KEY, name);
                }

                line.getChildren().add(compRegion);
                compRegion.getStyleClass().add("options-content");
                if (!AppFontSizes.hasSize(compRegion)) {
                    AppFontSizes.sm(compRegion);
                }

                pane.getChildren().add(line);
            } else if (entry.name() != null) {
                var line = new HBox();
                line.setFillHeight(true);
                line.prefWidthProperty().bind(pane.widthProperty());
                line.setSpacing(8);

                var name = new Label();
                name.textProperty().bind(entry.name());
                name.prefHeightProperty().bind(line.heightProperty());
                name.setMinWidth(Region.USE_PREF_SIZE);
                name.setAlignment(Pos.CENTER_LEFT);
                linkLabel(name, name, null, compRegion);
                name.setAccessibleRole(AccessibleRole.TEXT);
                name.accessibleTextProperty().bind(entry.name());
                nameRegions.add(name);
                line.visibleProperty().bind(compRegion.visibleProperty());
                line.managedProperty().bind(compRegion.managedProperty());
                line.getChildren().add(name);
                compRegion.getProperties().put(NAME_LABEL_KEY, name);

                line.getChildren().add(compRegion);
                HBox.setHgrow(compRegion, Priority.ALWAYS);

                pane.getChildren().add(line);
            } else {
                pane.getChildren().add(compRegion);
            }

            var last = entry.equals(entries.getLast());
            if (!last) {
                Spacer spacer = new Spacer(7, Orientation.VERTICAL);
                pane.getChildren().add(spacer);
                spacer.visibleProperty().bind(compRegion.visibleProperty());
                spacer.managedProperty().bind(compRegion.managedProperty());
            }
        }

        if (entries.size() == 1 && firstComp != null) {
            firstComp.visibleProperty().subscribe(v -> {
                pane.setVisible(v);
            });
            firstComp.managedProperty().subscribe(v -> {
                pane.setManaged(v);
            });
        }

        // These have to be added after the listeners above, as they depend on the updated state of the pane
        for (Region compRegion : compRegions) {
            compRegion.managedProperty().addListener((observable, oldValue, newValue) -> {
                updateSeparators(findOutermostPane(pane), false);
            });
        }
        updateSeparators(pane, false);

        for (Region nameRegion : nameRegions) {
            nameRegion.setPrefWidth(Region.USE_COMPUTED_SIZE);
        }

        if (entries.stream().anyMatch(entry -> entry.name() != null && entry.description() == null)) {
            var nameWidthBinding = Bindings.createDoubleBinding(
                    () -> {
                        return nameRegions.stream()
                                .map(Region::getWidth)
                                .filter(aDouble -> aDouble > 0.0)
                                .max(Double::compareTo)
                                .orElse(Region.USE_COMPUTED_SIZE);
                    },
                    nameRegions.stream().map(Region::widthProperty).toList().toArray(new Observable[0]));
            BindingsHelper.preserve(pane, nameWidthBinding);
            nameWidthBinding.addListener((observableValue, number, t1) -> {
                Platform.runLater(() -> {
                    for (Region nameRegion : nameRegions) {
                        nameRegion.setPrefWidth(t1.doubleValue());
                    }
                });
            });
        }

        Region finalFirstComp = firstComp;
        pane.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (!newValue) {
                return;
            }

            var failed = checks.stream()
                    .filter(check -> check.getValidationResult().getMessages().size() > 0)
                    .findFirst();

            Node target = null;
            if (failed.isPresent()) {
                var targets = failed.get().getTargets();
                if (targets.size() > 0) {
                    target = targets.getFirst();
                }
            } else {
                if (finalFirstComp != null) {
                    target = finalFirstComp;
                }
            }

            if (target != null) {
                findFocusTarget(target, pane).requestFocus();
            }
        });

        return pane;
    }

    private static Node findFocusTarget(Node target, Pane pane) {
        var label = Platform.isAccessibilityActive() ? findNameLabel(target, pane) : null;
        if (label == null) {
            return target;
        }

        var input = !label.isFocusTraversable() ? AccessibilityHelper.findInput(target) : null;
        return input != null ? input : label;
    }

    // The label only has to be focusable by itself if there is no reachable input that is announced with it
    private static void linkLabel(
            Label name, Region labelRegion, ObservableValue<String> description, Region compRegion) {
        var focusable = Platform.accessibilityActiveProperty().and(compRegion.visibleProperty());
        var input = AccessibilityHelper.findInput(compRegion);
        // The input of a nested option is already named by its own label
        if (input != null && input.queryAccessibleAttribute(AccessibleAttribute.LABELED_BY) == null) {
            // Don't use the accessible text for this, as it replaces the value of text fields and combo boxes
            name.setLabelFor(input);
            if (description != null && !input.accessibleHelpProperty().isBound()) {
                input.accessibleHelpProperty().bind(description);
            }
            focusable = focusable.and(
                    input.disabledProperty().or(input.focusTraversableProperty().not()));
        }
        labelRegion.focusTraversableProperty().bind(focusable);
    }

    // Options in the content of another option, e.g. of a choice, are not directly nested and are handled on their own
    private static Pane findOutermostPane(Pane pane) {
        var current = pane;
        while (current.getParent() instanceof Pane parent && parent.getStyleClass().contains("options-comp")) {
            current = parent;
        }
        return current;
    }

    // Marks all options that follow other visible content, so not the first ones after a title
    private static boolean updateSeparators(Pane pane, boolean hasPrevious) {
        for (var child : pane.getChildren()) {
            if (!child.isManaged() || child instanceof Spacer) {
                continue;
            }

            if (child.getStyleClass().contains("title-header")) {
                hasPrevious = false;
            } else if (child instanceof Pane nested && child.getStyleClass().contains("options-comp")) {
                hasPrevious = updateSeparators(nested, hasPrevious);
            } else {
                child.pseudoClassStateChanged(SEPARATED, hasPrevious);
                hasPrevious = true;
            }
        }
        return hasPrevious;
    }

    public static void scrollToFirstFailedCheck(Validator validator) {
        validator.getFailedChecks().stream()
                .flatMap(check -> check.getTargets().stream())
                .filter(OptionsComp::isShowing)
                .min(Comparator.comparingDouble(
                        n -> n.localToScene(n.getLayoutBounds()).getMinY()))
                .ifPresent(target -> JfxHelper.scrollIntoView(target, findNameLabel(target, null)));
    }

    private static boolean isShowing(Node node) {
        if (node.getScene() == null) {
            return false;
        }

        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return true;
    }

    // Stop at the pane, otherwise an unnamed nested target would resolve to the label of an outer entry
    private static Node findNameLabel(Node target, Node pane) {
        for (Node n = target; n != null && n != pane; n = n.getParent()) {
            if (n.getProperties().get(NAME_LABEL_KEY) instanceof Node label) {
                return label;
            }
        }
        return null;
    }

    public record Entry(
            ObservableValue<String> description,
            String documentationLink,
            ObservableValue<String> name,
            AbstractRegionBuilder<?, ?> comp) {}
}
