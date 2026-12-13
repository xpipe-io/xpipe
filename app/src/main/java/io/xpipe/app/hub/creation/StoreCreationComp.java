package io.xpipe.app.hub.creation;

import io.xpipe.app.comp.base.*;
import io.xpipe.app.platform.OptionsBuilder;

import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.control.skin.ScrollPaneSkin;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import net.synedra.validatorfx.GraphicDecorationStackPane;

public class StoreCreationComp extends ModalOverlayContentComp {

    private final StoreCreationModel model;

    public StoreCreationComp(StoreCreationModel model) {
        this.model = model;
    }

    @Override
    protected void setModalOverlay(ModalOverlay modalOverlay) {
        super.setModalOverlay(modalOverlay);
        model.getShowing().set(modalOverlay != null);
    }

    private OptionsBuilder createStoreProperties() {
        var nameKey = model.storeTypeNameKey();
        var built = new OptionsBuilder()
                .name(nameKey + "Name")
                .description(model.isTemplate() ? nameKey + "TemplateNameDescription" : nameKey + "NameDescription")
                .addString(model.getName())
                .nonNullIf(new ReadOnlyBooleanWrapper(!model.isTemplate()));
        return built;
    }

    private Region createLayout() {
        var layout = new VBox();
        layout.getStyleClass().add("store-creator");
        var providerChoice = new StoreProviderChoiceComp(model.getFilter(), model.getProvider());
        providerChoice.maxWidth(2000);
        var provider = model.getProvider().getValue() != null
                ? model.getProvider().getValue()
                : providerChoice.getProviders().getFirst();
        var showProviders = (!model.isStaticDisplay() && provider.showProviderChoice())
                || (model.isStaticDisplay() && provider.showProviderChoice());
        if (model.isStaticDisplay() || providerChoice.getProviders().size() == 1) {
            providerChoice.apply(struc -> struc.setDisable(true));
        }

        if (showProviders) {
            layout.getChildren().addFirst(providerChoice.build());
        }
        layout.getChildren().add(new Region());

        model.getProvider().subscribe(n -> {
            if (n != null) {
                var showsExistingStore = model.getExistingEntry() != null
                        && model.getExistingEntry().getStore().equals(model.getStore().getValue());
                var d = n.guiDialog(model, model.getStore());
                model.getActiveDialog().set(d);
                if (d == null) {
                    return;
                }

                model.onStoreDialogBuilt(showsExistingStore);

                var valSp = new GraphicDecorationStackPane();
                valSp.getStyleClass().add("decoration-pane");
                valSp.setFocusTraversable(false);

                var full = new OptionsBuilder();

                // Start focus on top for newly created stores
                if (model.getExistingEntry() == null) {
                    d.getOptions().disableFirstIncompleteFocus();
                    full.disableFirstIncompleteFocus();
                }

                full.sub(d.getOptions());

                if (!model.isQuickConnect()) {
                    var propOptions = createStoreProperties();
                    full.sub(propOptions);
                }

                var comp = full.buildComp();
                var region = comp.style("store-creator-options").build();
                valSp.getChildren().add(region);

                // Binding to the content height lags one layout pass behind, causing flicker and missed resizes
                var sp = new ScrollPane(valSp) {
                    @Override
                    protected double computePrefHeight(double width) {
                        var viewportWidth = getViewportBounds().getWidth();
                        return snappedTopInset()
                                + snappedBottomInset()
                                + valSp.prefHeight(viewportWidth > 0 ? viewportWidth : -1);
                    }
                };
                sp.setFocusTraversable(false);
                sp.setSkin(new ScrollPaneSkin(sp));
                sp.setFitToWidth(true);
                // The scroll pane viewport is a layout root, so content changes would not reach the modal otherwise
                valSp.needsLayoutProperty().addListener((obs, o, nl) -> {
                    if (nl) {
                        sp.requestLayout();
                    }
                });
                var vbar = (ScrollBar) sp.lookup(".scroll-bar:vertical");

                var topSep = new Separator();
                topSep.setPadding(new Insets(10, 0, 0, 0));
                topSep.visibleProperty().bind(vbar.visibleProperty().and(vbar.valueProperty().isNotEqualTo(0)));

                var bottomSep = new Separator();
                bottomSep.setPadding(new Insets(0, 0, 0, 0));
                bottomSep.visibleProperty().bind(vbar.visibleProperty().and(vbar.valueProperty().isNotEqualTo(1)));

                var vbox = new VBox(topSep, sp, bottomSep);
                VBox.setVgrow(sp, Priority.ALWAYS);

                layout.getChildren().set(showProviders ? 1 : 0, vbox);

                model.getValidator().setValue(full.buildEffectiveValidator());

                Platform.runLater(() -> {
                    region.requestFocus();
                });
            }
        });

        return layout;
    }

    @Override
    protected Region createSimple() {
        return createLayout();
    }
}
