package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.core.*;
import io.xpipe.app.platform.AccessibilityHelper;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.OsType;

import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableDoubleValue;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Button;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import atlantafx.base.controls.ModalPane;
import atlantafx.base.controls.ModalPaneSkin;
import atlantafx.base.layout.ModalBox;
import atlantafx.base.theme.Styles;
import atlantafx.base.util.Animations;
import net.synedra.validatorfx.GraphicDecorationStackPane;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

public class ModalOverlayComp extends RegionBuilder<Region> {

    private final BaseRegionBuilder<?, ?> background;
    private final Property<ModalOverlay> overlayContent;
    private final BooleanScope actionRunning = new BooleanScope(new SimpleBooleanProperty()).exclusive();

    public ModalOverlayComp(BaseRegionBuilder<?, ?> background, Property<ModalOverlay> overlayContent) {
        this.background = background;
        this.overlayContent = overlayContent;
    }

    @Override
    protected Region createSimple() {
        var lastShow = new SimpleObjectProperty<Instant>();
        var bgRegion = background.build();
        var modal = new ModalPane();
        modal.setSkin(new ModalPaneSkin(modal) {

            @Override
            protected void registerListeners() {
                super.registerListeners();

                contentWrapper.removeEventFilter(MouseEvent.MOUSE_PRESSED, mouseHandler);
                contentWrapper.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
                    var lastShowValue = lastShow.getValue();
                    if (lastShowValue != null
                            && java.time.Duration.between(lastShowValue, Instant.now())
                                            .toMillis()
                                    > 1000) {
                        mouseHandler.handle(event);
                    }
                });
            }

            @Override
            protected Timeline createCloseBlockedAnimation() {
                return new Timeline();
            }
        });
        modal.setInTransitionFactory(null);
        modal.setOutTransitionFactory(null);
        updateTransitions(modal);
        modal.focusedProperty().addListener((observable, oldValue, newValue) -> {
            var c = modal.getContent();
            if (newValue && c != null) {
                c.requestFocus();
            }
        });
        modal.getStyleClass().add("modal-overlay-comp");
        AppStyle.addSizePseudoClasses(modal);
        var pane = new StackPane(bgRegion, modal);
        pane.setAlignment(Pos.TOP_LEFT);
        pane.setPickOnBounds(false);
        pane.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                if (modal.isDisplay()) {
                    modal.requestFocus();
                } else {
                    bgRegion.requestFocus();
                }
            }
        });

        modal.contentProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue == null) {
                overlayContent.setValue(null);
                bgRegion.setDisable(false);
                bgRegion.requestFocus();
            }

            if (newValue != null) {
                bgRegion.setDisable(true);
            }
        });

        modal.displayProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                lastShow.setValue(Instant.now());
            } else {
                overlayContent.setValue(null);
                bgRegion.setDisable(false);
                bgRegion.requestFocus();
            }
        });

        var buttonMap = new HashMap<ModalButton, Button>();

        modal.addEventHandler(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.SPACE) {
                if (actionRunning.get()) {
                    return;
                }

                var ov = overlayContent.getValue();
                if (ov != null) {
                    var def = ov.getButtons().stream()
                            .filter(modalButton -> modalButton instanceof ModalButton mb && mb.isDefaultButton())
                            .findFirst();
                    if (def.isPresent()) {
                        var mb = (ModalButton) def.get();
                        var foundButton = buttonMap.get(mb);
                        if (foundButton != null) {
                            foundButton.fire();
                        }
                    }
                }
            }
        });

        overlayContent.addListener((observable, oldValue, newValue) -> {
            PlatformThread.runLaterIfNeeded(() -> {
                if (oldValue != null && modal.isDisplay()) {
                    if (newValue == null) {
                        modal.hide(true);
                    }
                }

                if (oldValue != null) {
                    if (oldValue.getContent() instanceof ModalOverlayContentComp mocc) {
                        mocc.setModalOverlay(null);
                    }
                }

                try {
                    if (newValue != null) {
                        if (newValue.getContent() instanceof ModalOverlayContentComp mocc) {
                            mocc.setModalOverlay(newValue);
                        }
                        showModalBox(modal, newValue, buttonMap);
                    }
                } catch (Throwable t) {
                    AppLogs.get().logException(null, t);
                    Platform.runLater(() -> {
                        overlayContent.setValue(null);
                    });
                }
            });
        });

        var current = overlayContent.getValue();
        if (current != null) {
            try {
                showModalBox(modal, current, buttonMap);
            } catch (Throwable t) {
                AppLogs.get().logException(null, t);
                Platform.runLater(() -> {
                    overlayContent.setValue(null);
                });
            }
        }

        return pane;
    }

    private void updateTransitions(ModalPane modal) {
        var animate = OsType.ofLocal() != OsType.LINUX && !AccessibilityHelper.isReducedMotion();
        // Replacing a factory drops the listeners of a running transition, so only do it on an actual change
        if (animate == (modal.getInTransitionFactory() != null)) {
            return;
        }

        modal.setInTransitionFactory(animate ? node -> Animations.fadeIn(node, Duration.millis(150)) : null);
        modal.setOutTransitionFactory(animate ? node -> Animations.fadeOut(node, Duration.millis(50)) : null);
    }

    private void showModalBox(ModalPane modal, ModalOverlay overlay, Map<ModalButton, Button> buttonMap) {
        buttonMap.clear();
        updateTransitions(modal);
        var modalBox = toBox(modal, overlay, buttonMap);
        modal.setPersistent(overlay.isRequireCloseButtonForClose());
        modal.show(modalBox);
        if (!overlay.isHasCloseButton() || overlay.getTitle() == null) {
            var closeButton = modalBox.lookup(".close-button");
            if (closeButton != null) {
                closeButton.setVisible(false);
            }
        }
        modal.requestFocus();
    }

    private Region toBox(ModalPane pane, ModalOverlay newValue, Map<ModalButton, Button> buttonMap) {
        if (newValue.getContent() instanceof ModalOverlayContentComp mocc) {
            var busy = mocc.busy();
            if (busy != null) {
                var loading = new LoadingOverlayComp(
                        RegionBuilder.of(() -> createModalBox(pane, newValue, buttonMap)), busy, true);
                return loading.build();
            }
        }

        return createModalBox(pane, newValue, buttonMap);
    }

    private ModalBox createModalBox(ModalPane pane, ModalOverlay newValue, Map<ModalButton, Button> buttonMap) {
        Region r = newValue.getContent().build();
        var validatorPane = new GraphicDecorationStackPane();
        validatorPane.getChildren().add(r);

        var content = new VBox(validatorPane);
        content.getStyleClass().add("content");
        content.focusedProperty().addListener((o, old, n) -> {
            if (n) {
                r.requestFocus();
            }
        });
        content.setSpacing(20);

        if (newValue.getTitle() != null) {
            var l = new LabelComp(
                    newValue.getTitle(),
                    new ReadOnlyObjectWrapper<>(newValue.getGraphic()));
            l.style("title");
            l.apply(struc -> {
                struc.setGraphicTextGap(8);
                AppFontSizes.xl(struc);
            });
            content.getChildren().addFirst(l.build());
        } else {
            content.getChildren().addFirst(RegionBuilder.vspacer(0).build());
        }

        if (newValue.getButtons().size() > 0) {
            var max = new SimpleDoubleProperty();
            var buttonBar = new HBox();
            buttonBar.getStyleClass().add("button-bar");
            buttonBar.setSpacing(10);
            buttonBar.setAlignment(Pos.CENTER_RIGHT);
            // We don't want snapping, we need exact values for the button width calculation
            buttonBar.setSnapToPixel(false);
            var maxNode = new SimpleObjectProperty<Region>();
            for (var o : newValue.getButtons()) {
                var node = o instanceof ModalButton mb ? toButton(mb) : ((BaseRegionBuilder<?, ?>) o).build();
                if (o instanceof ModalButton mb) {
                    buttonMap.put(mb, (Button) node);

                    // Make sure that all button retain the correct min width
                    node.widthProperty().addListener((observable, oldValue, n) -> {
                        var d = Math.clamp(n.doubleValue(), 70.0, 200.0);
                        if (d > max.get()) {
                            max.set(d);
                            maxNode.set(node);
                        }
                    });
                    // Let largest button use its own pref size to always take the pref width, even if constrained
                    // and make users use max size
                    node.minWidthProperty()
                            .bind(Bindings.createDoubleBinding(
                                    () -> {
                                        if (node.equals(maxNode.get())) {
                                            if (node.getWidth() <= 70) {
                                                return 70.0;
                                            } else {
                                                return Region.USE_PREF_SIZE;
                                            }
                                        } else {
                                            return max.get();
                                        }
                                    },
                                    maxNode,
                                    node.widthProperty(),
                                    max));
                    node.prefHeightProperty().bind(buttonBar.heightProperty());
                }
                buttonBar.getChildren().add(node);
            }
            content.getChildren().add(buttonBar);
            VBox.setMargin(buttonBar, new Insets(4, 0, 0, 0));
            AppFontSizes.base(buttonBar);
        }

        var modalBox = new ModalBox(pane, content) {

            @Override
            protected void setCloseButtonPosition() {
                setTopAnchor(closeButton, 17d);
                if (OsType.ofLocal() == OsType.MACOS) {
                    setLeftAnchor(closeButton, 19d);
                } else {
                    setRightAnchor(closeButton, 19d);
                }
            }

            @Override
            protected void setMinimizeButtonPosition() {
                setTopAnchor(minimizeButton, 17d);
                if (OsType.ofLocal() == OsType.MACOS) {
                    setLeftAnchor(minimizeButton, 45d);
                } else {
                    setRightAnchor(minimizeButton, 45d);
                }
            }
        };
        modalBox.setAccessibleRole(AccessibleRole.DIALOG);
        if (newValue.getTitle() != null) {
            modalBox.accessibleTextProperty().bind(PlatformThread.sync(newValue.getTitle()));
        }
        modalBox.setClearOnClose(true);
        if (newValue.getHideAction() != null) {
            modalBox.setOnMinimize(event -> {
                newValue.getHideAction().run();
                event.consume();
            });
        }
        modalBox.setOnClose(event -> {
            overlayContent.setValue(null);
            event.consume();
        });
        content.maxHeightProperty().bind(pane.heightProperty().subtract(40));
        modalBox.minHeightProperty().bind(content.heightProperty());

        content.prefWidthProperty().bind(modalBox.widthProperty());
        modalBox.setMinWidth(100);
        modalBox.prefWidthProperty().bind(modalBoxWidth(pane, r));
        modalBox.maxWidthProperty().bind(modalBox.prefWidthProperty());
        modalBox.setMaxHeight(Region.USE_PREF_SIZE);
        modalBox.focusedProperty().addListener((o, old, n) -> {
            if (n) {
                content.requestFocus();
            }
        });

        return modalBox;
    }

    private ObservableDoubleValue modalBoxWidth(ModalPane pane, Region r) {
        return Bindings.createDoubleBinding(
                () -> {
                    var max =
                            pane.getWidth() - (AppSizeBreakpoints.portraitMode().get() ? 30 : 120);
                    if (r.getPrefWidth() != Region.USE_COMPUTED_SIZE) {
                        return Math.min(max, r.getPrefWidth() + 50);
                    }
                    return max;
                },
                AppSizeBreakpoints.portraitMode(),
                pane.widthProperty(),
                r.prefWidthProperty());
    }

    private Button toButton(ModalButton mb) {
        var button = new Button(mb.getKey() != null ? AppI18n.get(mb.getKey()) : null);
        if (mb.isDefaultButton()) {
            button.getStyleClass().add(Styles.ACCENT);
        }
        for (Consumer<Button> augment : mb.getAugments()) {
            augment.accept(button);
        }
        button.managedProperty().bind(button.visibleProperty());
        button.setOnAction(event -> {
            if (actionRunning.get()) {
                return;
            }

            if (mb.getAction() != null) {
                try (var ignored = actionRunning.start()) {
                    mb.getAction().run();
                }
            }
            if (mb.isClose()) {
                overlayContent.setValue(null);
            }
            event.consume();
        });
        return button;
    }
}
