package io.xpipe.app.hub.creation;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.hub.category.StoreCategoryChoiceComp;
import io.xpipe.app.hub.category.StoreCategoryWrapper;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.hub.list.StoreFilter;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.hub.section.StoreSectionMiniComp;
import io.xpipe.app.hub.section.StoreSectionSelector;
import io.xpipe.app.hub.section.StoreSectionState;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.MenuHelper;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.DataStoreProvider;
import io.xpipe.app.util.OsType;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.VBox;
import javafx.stage.WindowEvent;

import atlantafx.base.controls.Popover;
import lombok.RequiredArgsConstructor;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

@RequiredArgsConstructor
public class StoreChoicePopover<T extends DataStore> {

    private final DataStoreEntry self;
    private final Property<DataStoreEntryRef<T>> selected;
    private final Class<?> storeClass;
    private final Predicate<DataStoreEntryRef<T>> applicableCheck;
    private final StoreCategoryWrapper rootCategory;
    private final StoreCategoryWrapper explicitCategory;
    private final boolean requireComplete;
    private final String titleKey;
    private final String noMatchKey;
    private final DataStoreCreationCategory creationCategory;
    private Consumer<Popover> consumer;
    private Popover popover;

    public void withPopover(Consumer<Popover> consumer) {
        this.consumer = consumer;
    }

    public void show(Node node) {
        var p = getPopover();
        if (!p.isShowing()) {
            p.show(node);
        } else {
            p.hide();
        }
    }

    public void hide() {
        if (popover != null) {
            popover.hide();
        }
    }

    private static boolean isShownInCategory(StoreCategoryWrapper category, StoreEntryWrapper wrapper) {
        var entryCategory = wrapper.getCategory().getValue();
        if (entryCategory == null) {
            return false;
        }

        if (entryCategory.equals(category)) {
            return true;
        }

        // Top level categories always show the entries of their children
        if (category.getParent() != null
                && !AppPrefs.get().showChildCategoriesInParentCategory().get()) {
            return false;
        }

        return DataStorage.get()
                .getCategoryParentHierarchy(entryCategory.getCategory())
                .contains(category.getCategory());
    }

    private Popover getPopover() {
        // Rebuild popover if we have a non-null condition to allow for the content to be updated in case the condition
        // changed
        // On Linux, reshowing a previously shown popover window results in a black flicker, so always rebuild it there
        var rebuild = applicableCheck != null || OsType.ofLocal() == OsType.LINUX;
        if (popover == null || (rebuild && !popover.isShowing())) {
            var cur = StoreViewState.get().getActiveCategory().getValue();
            var selectedCategory = new SimpleObjectProperty<>(
                    explicitCategory != null
                            ? explicitCategory
                            : (rootCategory != null
                                    ? (rootCategory.getRoot().equals(cur.getRoot()) ? cur : rootCategory)
                                    : cur));
            var storeFilter = new SimpleObjectProperty<StoreFilter>();
            popover = new Popover();
            Predicate<StoreEntryWrapper> applicable = storeEntryWrapper -> {
                var e = storeEntryWrapper.getEntry();

                if (self != null
                        && (e.equals(self)
                                || DataStorage.get().getStoreParentHierarchy(e).contains(self))) {
                    return false;
                }

                // Check if load failed
                if (e.getStore() == null) {
                    return false;
                }

                return storeClass.isAssignableFrom(e.getStore().getClass())
                        && (!requireComplete || e.getValidity().isUsable())
                        && (applicableCheck == null || applicableCheck.test(e.ref()))
                        // Choosing it would create a circular reference
                        && (self == null
                                || !DataStorage.get().getDependencies(e).contains(self.ref()));
            };

            var initialCategory = selectedCategory.get();
            var applicableMatch = initialCategory != null
                    && StoreViewState.get().getAllEntries().getList().stream()
                            .anyMatch(w -> applicable.test(w) && isShownInCategory(initialCategory, w));
            var fallback = !applicableMatch && explicitCategory == null && rootCategory != null;
            if (fallback) {
                selectedCategory.set(rootCategory);
            }

            var applicableCount = StoreViewState.get().getAllEntries().getList().stream()
                    .filter(applicable)
                    .count();
            var initialExpanded = applicableCount < 20;

            // Don't use the showing property, as its listeners are only called after the window is already visible
            // The content would then be updated and resized while being shown, resulting in a flicker
            var enabled = new SimpleBooleanProperty();
            popover.addEventHandler(WindowEvent.WINDOW_SHOWING, e -> enabled.set(true));
            popover.addEventHandler(WindowEvent.WINDOW_HIDDEN, e -> enabled.set(false));

            var selector = new StoreSectionSelector() {

                @Override
                public boolean excludeNonShown() {
                    return false;
                }

                @Override
                public boolean matches(StoreEntryWrapper wrapper) {
                    return applicable.test(wrapper);
                }
            };
            var sectionState = new StoreSectionState(
                    storeFilter, selector, selectedCategory, FXCollections.emptyObservableList(), enabled);
            var section = new StoreSectionMiniComp(
                    sectionState.getRootSection(),
                    (s, comp) -> {
                        if (!applicable.test(s.getWrapper())) {
                            comp.disable(new ReadOnlyBooleanWrapper(true));
                        }
                    },
                    sec -> {
                        if (applicable.test(sec.getWrapper())) {
                            this.selected.setValue(sec.getWrapper().getEntry().ref());
                            popover.hide();
                        }
                    },
                    initialExpanded);

            var category = new StoreCategoryChoiceComp(
                    rootCategory != null ? rootCategory.getRoot() : null,
                    StoreViewState.get().getActiveCategory(),
                    selectedCategory,
                    explicitCategory == null && !fallback,
                    ignored -> true);
            var filter = FilterComp.ofStoreFilter(storeFilter).hgrow();

            var addButton = creationCategory != null && creationCategory.getDefaultProvider() != null
                    ? new ButtonComp(null, new LabelGraphic.IconGraphic("mdi2p-plus"), () -> {
                                StoreCreationDialog.showCreation(
                                        null,
                                        DataStoreProvider.byId(creationCategory.getDefaultProvider())
                                                .orElseThrow()
                                                .defaultStore(DataStorage.get().getSelectedCategory()),
                                        creationCategory,
                                        ignored -> {},
                                        false);
                            })
                            .describe(d -> d.nameKey("addConnection"))
                    : RegionBuilder.of(() -> {
                                var m = MenuHelper.createMenuButton();
                                m.setGraphic(new FontIcon("mdi2p-plus-box-outline"));
                                m.setMaxHeight(100);
                                m.setMinHeight(0);
                                StoreCreationMenu.addButtons(m.getItems(), false);
                                return m;
                            })
                            .describe(d -> d.nameKey("addConnection"))
                            .padding(new Insets(-5));

            var top = new InputGroupComp(List.of(category, filter, addButton))
                    .setMainReference(category)
                    .apply(struc -> {
                        // Ugly solution to focus the text field
                        // Somehow this does not work through the normal on shown listeners
                        struc.getChildren().get(0).focusedProperty().addListener((observable, oldValue, newValue) -> {
                            if (newValue) {
                                struc.getChildren().get(1).requestFocus();
                            }
                        });
                    })
                    .build();

            var shownChildren = sectionState.getRootSection().getShownChildren().getList();
            var emptyText = Bindings.createStringBinding(
                    () -> {
                        var count = StoreViewState.get().getAllEntries().getList().stream()
                                .filter(applicable)
                                .count();
                        if (count == 0) {
                            return AppI18n.get(noMatchKey);
                        }

                        return shownChildren.isEmpty() ? AppI18n.get("noMatchingEntries") : null;
                    },
                    StoreViewState.get().getAllEntries().getList(),
                    shownChildren);
            var emptyLabel =
                    new LabelComp(emptyText, new ReadOnlyObjectWrapper<>(new LabelGraphic.IconGraphic("mdi2f-filter")));
            emptyLabel.fontSm();
            emptyLabel.hide(BindingsHelper.map(emptyText, s -> s == null));
            emptyLabel.minHeight(80);

            var listStack = new StackComp(List.of(emptyLabel, section));
            listStack.vgrow();

            var r = listStack.build();
            var content = new VBox(top, r);
            content.setSpacing(6);
            content.setFillWidth(true);
            content.getStyleClass().add("choice-comp-content");
            content.setPrefWidth(480);
            content.setMaxHeight(430);

            popover.setContentNode(content);
            popover.setCloseButtonEnabled(true);
            popover.setArrowLocation(Popover.ArrowLocation.TOP_CENTER);
            popover.setHeaderAlwaysVisible(true);
            popover.setDetachable(true);
            popover.setTitle(AppI18n.get(titleKey));
            popover.setAutoHide(!AppPrefs.get().limitedTouchscreenMode().get());
            AppFontSizes.xs(popover.getContentNode());

            popover.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (event.getCode() == KeyCode.ESCAPE) {
                    popover.hide();
                    event.consume();
                }
            });

            // Hide on connection creation dialog
            // Only listen while shown, as the global overlay list would otherwise keep every popover alive
            ListChangeListener<ModalOverlay> hideOnOverlay = c -> popover.hide();
            popover.addEventHandler(WindowEvent.WINDOW_SHOWN, e -> {
                AppDialog.getModalOverlaysRaw().addListener(hideOnOverlay);
            });
            popover.addEventHandler(WindowEvent.WINDOW_HIDDEN, e -> {
                AppDialog.getModalOverlaysRaw().removeListener(hideOnOverlay);
            });

            if (consumer != null) {
                consumer.accept(popover);
            }
        }

        return popover;
    }
}
