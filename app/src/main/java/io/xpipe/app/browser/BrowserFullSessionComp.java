package io.xpipe.app.browser;

import io.xpipe.app.browser.file.BrowserConnectionListComp;
import io.xpipe.app.browser.file.BrowserConnectionListFilterComp;
import io.xpipe.app.browser.file.BrowserTransferComp;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreFilter;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.InputHelper;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.ObservableSubscriber;
import io.xpipe.app.util.ThreadHelper;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.ListChangeListener;
import javafx.collections.MapChangeListener;
import javafx.geometry.Insets;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.AnchorPane;
import javafx.scene.layout.Region;
import javafx.scene.shape.Rectangle;

import java.util.HashMap;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

public class BrowserFullSessionComp extends SimpleRegionBuilder {

    private final BrowserFullSessionModel model;

    public BrowserFullSessionComp(BrowserFullSessionModel model) {
        this.model = model;
    }

    @Override
    protected Region createSimple() {
        var filterTrigger = new ObservableSubscriber();
        var left = RegionBuilder.of(() -> createLeftSide(filterTrigger));

        var leftSplit = new SimpleDoubleProperty();
        var rightSplit = new SimpleDoubleProperty();
        var tabs = new BrowserSessionTabsComp(model, leftSplit, rightSplit);
        tabs.apply(struc -> {
            struc.setViewOrder(1);
            struc.setPickOnBounds(false);
            AnchorPane.setTopAnchor(struc, 0.0);
            AnchorPane.setBottomAnchor(struc, 0.0);
            AnchorPane.setLeftAnchor(struc, 0.0);
            AnchorPane.setRightAnchor(struc, 0.0);
        });

        left.apply(struc -> {
            struc.paddingProperty()
                    .bind(Bindings.createObjectBinding(
                            () -> new Insets(tabs.getHeaderHeight().get(), 0, 0, 0), tabs.getHeaderHeight()));
        });
        var loadingIndicator = new LoadingIconComp(model.getBusy(), AppFontSizes::xxxl)
                .apply(struc -> {
                    AnchorPane.setTopAnchor(struc, 0.0);
                    AnchorPane.setRightAnchor(struc, 0.0);
                })
                .style("tab-loading-indicator");

        var pinnedStack = createSplitStack(rightSplit, tabs);

        var loadingStack = new AnchorComp(List.of(tabs, pinnedStack, loadingIndicator));
        loadingStack.apply(struc -> struc.setPickOnBounds(false));
        var delayedStack = new DelayedInitComp(
                left, () -> StoreViewState.get() != null && StoreViewState.get().isInitialized());
        var splitPane = new LeftSplitPaneComp(delayedStack, loadingStack)
                .withInitialWidth(AppLayoutModel.get().getSavedState().getBrowserConnectionsWidth())
                .withOnDividerChange(d -> {
                    if (d > 0.0) {
                        AppLayoutModel.get().getSavedState().setBrowserConnectionsWidth(d);
                    }
                    leftSplit.set(d);
                });
        splitPane.applyStructure(struc -> {
            struc.getLeft().setMinWidth(270);
            struc.getLeft().setMaxWidth(500);
            struc.get().setPickOnBounds(false);
        });

        splitPane.apply(struc -> {
            struc.skinProperty().subscribe(newValue -> {
                if (newValue != null) {
                    Platform.runLater(() -> {
                        struc.getChildrenUnmodifiable().forEach(node -> {
                            node.setClip(null);
                            node.setPickOnBounds(false);
                        });
                        struc.lookupAll(".split-pane-divider").forEach(node -> node.setViewOrder(-1));
                    });
                }
            });
        });
        splitPane.apply(struc -> {
            InputHelper.onKeyCombination(
                    struc, new KeyCodeCombination(KeyCode.F, KeyCombination.SHORTCUT_DOWN), false, keyEvent -> {
                        filterTrigger.trigger();
                        keyEvent.consume();
                    });
        });
        splitPane.style("browser");
        var r = splitPane.build();
        return r;
    }

    private Region createLeftSide(ObservableSubscriber filterTrigger) {
        Predicate<StoreEntryWrapper> applicable = storeEntryWrapper -> {
            if (!storeEntryWrapper.getEntry().getValidity().isUsable()) {
                return false;
            }

            if (storeEntryWrapper.getEntry().getStore() instanceof ShellStore) {
                return true;
            }

            return storeEntryWrapper.getEntry().getProvider().launchBrowser(model, storeEntryWrapper.getEntry(), null)
                    != null;
        };
        BiConsumer<StoreEntryWrapper, BooleanProperty> action = (w, busy) -> {
            var entry = w.getEntry();
            if (!entry.getValidity().isUsable()) {
                return;
            }

            var a = entry.getProvider().launchBrowser(model, entry, busy);
            if (a != null) {
                ThreadHelper.runFailableAsync(() -> {
                    a.run();
                });
            }
        };

        var category = new SimpleObjectProperty<>(
                StoreViewState.get().getActiveCategory().getValue());
        var filter = new SimpleObjectProperty<StoreFilter>();
        var bookmarkTopBar = new BrowserConnectionListFilterComp(filterTrigger, category, filter);
        var bookmarksList = new BrowserConnectionListComp(
                BindingsHelper.map(
                        model.getSelectedEntry(),
                        v -> v instanceof BrowserStoreSessionTab<?> st
                                ? st.getEntry().get()
                                : null),
                applicable,
                action,
                category,
                filter);
        var bookmarksContainer = new StackComp(List.of(bookmarksList)).style("bookmarks-container");
        bookmarksContainer
                .apply(struc -> {
                    var rec = new Rectangle();
                    rec.setSmooth(false);
                    rec.widthProperty().bind(struc.widthProperty());
                    rec.heightProperty().bind(struc.heightProperty());
                    // A rounded clip renders the content and the clip to offscreen buffers first
                    if (!AppPrefs.get().performanceMode().get()) {
                        rec.setArcHeight(11);
                        rec.setArcWidth(11);
                    }
                    struc.getChildren().getFirst().setClip(rec);
                })
                .vgrow();
        var localDownloadStage = new BrowserTransferComp(model.getLocalTransfersStage())
                .hide(Bindings.createBooleanBinding(
                        () -> {
                            if (model.getSessionEntries().size() == 0) {
                                return true;
                            }

                            return false;
                        },
                        model.getSessionEntries(),
                        model.getSelectedEntry()));
        localDownloadStage.prefHeight(200);
        localDownloadStage.maxHeight(200);
        var vertical = new VerticalComp(List.of(bookmarkTopBar, bookmarksContainer, localDownloadStage)).style("left");
        return vertical.build();
    }

    private StackComp createSplitStack(SimpleDoubleProperty rightSplit, BrowserSessionTabsComp tabs) {
        var cache = new HashMap<BrowserSessionTab, Region>();
        var splitStack = new StackComp(List.of());
        splitStack.apply(struc -> struc.setPickOnBounds(false));
        Runnable cleanCache = () -> {
            var all = model.getAllTabs();
            cache.keySet().removeIf(browserSessionTab -> !all.contains(browserSessionTab));
        };
        model.getSessionEntries().addListener((ListChangeListener<? super BrowserSessionTab>) c -> {
            PlatformThread.runLaterIfNeeded(cleanCache);
        });
        model.getSplits().addListener((MapChangeListener<? super BrowserSessionTab, ? super BrowserSessionTab>) c -> {
            PlatformThread.runLaterIfNeeded(cleanCache);
        });
        // The cleanup locks the model, which must not happen while the changed property is still locked
        // as background threads set these properties while holding the model lock
        model.getGlobalPinnedTab().addListener((observable, oldValue, newValue) -> {
            Platform.runLater(cleanCache);
        });
        splitStack.apply(struc -> {
            model.getEffectiveRightTab().subscribe((newValue) -> {
                PlatformThread.runLaterIfNeeded(() -> {
                    Platform.runLater(cleanCache);

                    if (newValue == null) {
                        struc.setMinWidth(0);
                        struc.setPrefWidth(Region.USE_COMPUTED_SIZE);
                        struc.setMaxWidth(Region.USE_COMPUTED_SIZE);
                        struc.getChildren().clear();
                        return;
                    }

                    var cached = cache.containsKey(newValue);
                    if (!cached) {
                        cache.put(newValue, newValue.comp().build());
                    }
                    var r = cache.get(newValue);
                    struc.getChildren().clear();
                    struc.getChildren().add(r);

                    struc.setMinWidth(rightSplit.get());
                    struc.setPrefWidth(rightSplit.get());
                    struc.setMaxWidth(rightSplit.get());
                });
            });

            rightSplit.addListener((observable, oldValue, newValue) -> {
                struc.setMinWidth(newValue.doubleValue());
                struc.setPrefWidth(newValue.doubleValue());
                struc.setMaxWidth(newValue.doubleValue());
            });

            var clip = new Rectangle();
            clip.setSmooth(false);
            clip.widthProperty().bind(struc.widthProperty());
            clip.heightProperty().bind(struc.heightProperty());
            struc.setClip(clip);

            AnchorPane.setBottomAnchor(struc, 0.0);
            AnchorPane.setRightAnchor(struc, 0.0);
            tabs.getHeaderHeight().subscribe(number -> {
                AnchorPane.setTopAnchor(struc, number.doubleValue());
            });
        });
        return splitStack;
    }
}
