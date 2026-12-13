package io.xpipe.app.browser.file;

import io.xpipe.app.core.window.AppWindowCorners;
import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.browser.menu.BrowserMenuProviders;
import io.xpipe.app.comp.*;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppSizeBreakpoints;
import io.xpipe.app.platform.InputHelper;
import io.xpipe.app.platform.MenuHelper;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.util.ContextMenuWrapper;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.GlobalTimer;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import atlantafx.base.controls.Spacer;
import org.kordamp.ikonli.javafx.FontIcon;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class BrowserFileSystemTabComp extends SimpleRegionBuilder {

    private final BrowserFileSystemTabModel model;
    private final boolean showStatusBar;

    public BrowserFileSystemTabComp(BrowserFileSystemTabModel model, boolean showStatusBar) {
        this.model = model;
        this.showStatusBar = showStatusBar;
    }

    @Override
    protected Region createSimple() {
        return createContent();
    }

    private Region createContent() {
        var root = new VBox();
        root.setMinWidth(190);
        var overview = new Button(null, new FontIcon("mdi2m-monitor"));
        overview.setOnAction(e -> model.cdAsync((FilePath) null));
        RegionDescriptor.builder()
                .nameKey("overview")
                .shortcut(new KeyCodeCombination(KeyCode.HOME, KeyCombination.ALT_DOWN))
                .build()
                .apply(overview);
        overview.disableProperty().bind(PlatformThread.sync(model.getInOverview()));
        InputHelper.onKeyCombination(
                root, new KeyCodeCombination(KeyCode.HOME, KeyCombination.ALT_DOWN), true, keyEvent -> {
                    overview.fire();
                    keyEvent.consume();
                });

        var backBtn = BrowserMenuProviders.byId("back", model, List.of()).toButton(root, model, List.of());
        var forthBtn = BrowserMenuProviders.byId("forward", model, List.of()).toButton(root, model, List.of());
        var refreshBtn = BrowserMenuProviders.byId("refresh", model, List.of()).toButton(root, model, List.of());
        // Don't handle key events for this button, we also have that available as a menu item
        var terminalBtn =
                BrowserMenuProviders.byId("openInTerminal", model, List.of()).toButton(new Region(), model, List.of());

        var menuButton = MenuHelper.createMenuButton();
        menuButton.setGraphic(new FontIcon("mdral-folder_open"));
        var cm = new ContextMenuWrapper(() -> new BrowserContextMenu(model, null, false));
        cm.installOnMouseClick(menuButton, mouseEvent -> mouseEvent.getButton() == MouseButton.PRIMARY, false);
        menuButton.disableProperty().bind(PlatformThread.sync(model.getInOverview()));
        RegionDescriptor.builder().nameKey("directoryOptions").build().apply(menuButton);

        var smallWidth = Bindings.createBooleanBinding(
                () -> {
                    return root.getWidth() < 550;
                },
                root.widthProperty());

        refreshBtn.managedProperty().bind(smallWidth.not());
        refreshBtn.visibleProperty().bind(refreshBtn.managedProperty());

        var terminalSupported =
                BrowserMenuProviders.byId("openInTerminal", model, List.of()).isApplicable(model, List.of());
        terminalBtn.managedProperty().bind(smallWidth.not().and(new ReadOnlyBooleanWrapper(terminalSupported)));
        terminalBtn
                .visibleProperty()
                .bind(terminalBtn.managedProperty().and(new ReadOnlyBooleanWrapper(terminalSupported)));

        var filter = new BrowserFileListFilterComp(model, model.getFilter())
                .hide(smallWidth)
                .buildStructure();

        var topBar = new HBox();
        topBar.setAlignment(Pos.CENTER);
        topBar.getStyleClass().add("top-bar");
        AppFontSizes.xl(topBar);
        var navBar = new BrowserNavBarComp(model).buildStructure();
        filter.textField().prefHeightProperty().bind(navBar.get().heightProperty());
        AppFontSizes.base(navBar.get());

        var leftBox = new HBox(overview, backBtn, forthBtn);
        leftBox.setFillHeight(true);
        leftBox.getStyleClass().add("button-bar");
        var rightBox = new HBox(filter.get(), refreshBtn, terminalBtn, menuButton);
        rightBox.setFillHeight(true);
        rightBox.getStyleClass().add("button-bar");

        topBar.getChildren().setAll(leftBox, new Spacer(6), navBar.get(), new Spacer(6), rightBox);
        topBar.setMinWidth(0);

        var showAll = Bindings.createBooleanBinding(
                () -> {
                    return !AppSizeBreakpoints.portraitMode().get()
                            || !navBar.textField().isFocused();
                },
                AppSizeBreakpoints.portraitMode(),
                navBar.textField().focusedProperty());
        leftBox.visibleProperty().bind(showAll);
        leftBox.managedProperty().bind(leftBox.visibleProperty());
        rightBox.visibleProperty().bind(showAll);
        rightBox.managedProperty().bind(leftBox.visibleProperty());
        topBar.getChildren().get(1).visibleProperty().bind(showAll);
        topBar.getChildren().get(1).managedProperty().bind(showAll);
        topBar.getChildren().get(3).visibleProperty().bind(showAll);
        topBar.getChildren().get(3).managedProperty().bind(showAll);

        if (model.getBrowserModel() instanceof BrowserFullSessionModel fullSessionModel) {
            var pinButton = new Button();
            RegionDescriptor.builder().nameKey("pinTab").build().apply(pinButton);
            pinButton
                    .graphicProperty()
                    .bind(PlatformThread.sync(Bindings.createObjectBinding(
                            () -> {
                                if (fullSessionModel.getGlobalPinnedTab().getValue() != model) {
                                    return new FontIcon("mdi2p-pin");
                                }

                                return new FontIcon("mdi2p-pin-off");
                            },
                            fullSessionModel.getGlobalPinnedTab())));
            pinButton.setOnAction(e -> {
                if (fullSessionModel.getGlobalPinnedTab().getValue() != model) {
                    fullSessionModel.pinTab(model);
                } else {
                    fullSessionModel.unpinTab();
                }
                e.consume();
            });
            pinButton.managedProperty().bind(smallWidth.not());
            pinButton.visibleProperty().bind(pinButton.managedProperty());
            rightBox.getChildren().add(1, pinButton);
            squaredSize(navBar.get(), pinButton, true);
        }

        squaredSize(navBar.get(), overview, true);
        squaredSize(navBar.get(), backBtn, true);
        squaredSize(navBar.get(), forthBtn, true);
        squaredSize(navBar.get(), refreshBtn, true);
        squaredSize(navBar.get(), terminalBtn, true);
        squaredSize(navBar.get(), menuButton, false);

        var content = createFileListContent();
        root.getChildren().addAll(topBar, content);
        VBox.setVgrow(content, Priority.ALWAYS);
        root.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                content.requestFocus();
            }
        });

        InputHelper.onKeyCombination(
                root, new KeyCodeCombination(KeyCode.F, KeyCombination.SHORTCUT_DOWN), true, keyEvent -> {
                    filter.toggleButton().fire();
                    filter.textField().requestFocus();
                    keyEvent.consume();
                });
        InputHelper.onKeyCombination(
                root, new KeyCodeCombination(KeyCode.L, KeyCombination.SHORTCUT_DOWN), true, keyEvent -> {
                    navBar.textField().requestFocus();
                    keyEvent.consume();
                });
        InputHelper.onKeyCombination(
                root, new KeyCodeCombination(KeyCode.H, KeyCombination.ALT_DOWN), true, keyEvent -> {
                    navBar.historyButton().fire();
                    keyEvent.consume();
                });
        InputHelper.onKeyCombination(
                root, new KeyCodeCombination(KeyCode.UP, KeyCombination.ALT_DOWN), true, keyEvent -> {
                    var p = model.getCurrentParentDirectory();
                    if (p != null) {
                        model.cdAsync(p.getPath().toString());
                    }
                    keyEvent.consume();
                });
        InputHelper.onKeyCombination(root, new KeyCodeCombination(KeyCode.BACK_SPACE), false, keyEvent -> {
            var p = model.getCurrentParentDirectory();
            if (p != null) {
                model.cdAsync(p.getPath().toString());
            }
            keyEvent.consume();
        });
        return root;
    }

    private void squaredSize(Region ref, Region toResize, boolean width) {
        if (width) {
            toResize.minWidthProperty().bind(ref.heightProperty());
        }
        toResize.minHeightProperty().bind(ref.heightProperty().add(-2));
        if (width) {
            toResize.maxWidthProperty().bind(ref.heightProperty());
        }
        toResize.maxHeightProperty().bind(ref.heightProperty().add(-2));
    }

    private Region createFileListContent() {
        var directoryView =
                new BrowserFileListComp(model.getFileList()).apply(struc -> VBox.setVgrow(struc, Priority.ALWAYS));
        var fileListElements = new ArrayList<BaseRegionBuilder<?, ?>>();
        fileListElements.add(directoryView);
        if (showStatusBar) {
            var statusBar = new BrowserStatusBarComp(model);
            fileListElements.add(statusBar);
        }
        var fileList = new VerticalComp(fileListElements)
                .style("browser-content")
                .style("color-box")
                .style("gray")
                .apply(struc -> AppWindowCorners.bindBottomCorner(struc, 4))
                .apply(struc -> {
                    struc.focusedProperty().addListener((observable, oldValue, newValue) -> {
                        if (newValue) {
                            struc.getChildren().getFirst().requestFocus();
                        }
                    });
                });

        // Delay show to hide file list changes happening
        // Not perfect, but covers most of the cases of small directories
        var showOverview = new SimpleBooleanProperty(true);
        model.getCurrentPath().subscribe(path -> {
            GlobalTimer.delay(
                    () -> {
                        showOverview.setValue(path == null);
                    },
                    Duration.ofMillis(250));
        });

        var home = new BrowserOverviewComp(model).style("browser-overview");
        var stack = new MultiContentComp(false, Map.of(home, showOverview, fileList, showOverview.not()));
        var r = stack.style("browser-content-container").build();
        r.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                if (r.getChildrenUnmodifiable().get(0).isVisible()) {
                    r.getChildrenUnmodifiable().getFirst().requestFocus();
                } else {
                    r.getChildrenUnmodifiable().get(1).requestFocus();
                }
            }
        });
        return r;
    }
}
