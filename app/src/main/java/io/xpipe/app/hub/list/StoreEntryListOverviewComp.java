package io.xpipe.app.hub.list;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.CountComp;
import io.xpipe.app.comp.base.IconButtonComp;
import io.xpipe.app.comp.base.LabelComp;
import io.xpipe.app.comp.base.VerticalComp;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.hub.creation.StoreCreationDialog;
import io.xpipe.app.hub.creation.StoreCreationMenu;
import io.xpipe.app.hub.section.StoreSectionSortMode;
import io.xpipe.app.identity.IdentityMode;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.MenuHelper;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.DataStoreProvider;
import io.xpipe.app.util.OsType;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;

import atlantafx.base.theme.Styles;
import atlantafx.base.theme.Tweaks;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.function.Function;

public class StoreEntryListOverviewComp extends SimpleRegionBuilder {

    private Region createHeaderBar() {
        var label = new Label();
        var name = BindingsHelper.flatMapNullable(
                StoreViewState.get().getActiveCategory(),
                categoryWrapper -> AppI18n.observable(
                        categoryWrapper.getRoot().equals(StoreViewState.get().getAllConnectionsCategory())
                                ? "connections"
                                : categoryWrapper
                                                .getRoot()
                                                .equals(StoreViewState.get().getAllScriptsCategory())
                                        ? "scripts"
                                        : "identities"));
        label.textProperty().bind(name);
        label.getStyleClass().add("name");

        var allCount = StoreViewState.get()
                .entriesCount(
                        storeEntryWrapper -> {
                            var rootCategory =
                                    storeEntryWrapper.getCategory().getValue().getRoot();
                            var inRootCategory = StoreViewState.get()
                                    .getActiveCategory()
                                    .getValue()
                                    .getRoot()
                                    .equals(rootCategory);
                            return inRootCategory;
                        },
                        StoreViewState.get().getActiveCategory());
        var count = new CountComp(allCount, allCount, Function.identity());

        var c = count.build();
        var spacer = new Region();
        spacer.setMinWidth(10);
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var mode = createIdentityModeLabel();
        var topBar = new HBox(label, c, spacer, mode);
        if (OsType.ofLocal() == OsType.MACOS) {
            AppFontSizes.xxxl(label);
            AppFontSizes.xxxl(c);
        } else {
            AppFontSizes.xxl(label);
            AppFontSizes.xxl(c);
        }
        AppFontSizes.base(mode);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.getStyleClass().add("top");
        return topBar;
    }

    private Label createIdentityModeLabel() {
        var identityMode = StoreViewState.get().getIdentityMode();
        var label = new Label();
        label.textProperty()
                .bind(identityMode.flatMap(m -> m.getDisplayName()));
        label.graphicProperty().bind(BindingsHelper.map(identityMode, m -> new FontIcon(m.getIcon())));
        label.setGraphicTextGap(5);
        label.getStyleClass().add("identity-mode");
        var nonDefault = identityMode.map(m -> !m.equals(IdentityMode.DEFAULT));
        label.visibleProperty().bind(nonDefault);
        label.managedProperty().bind(nonDefault);
        return label;
    }

    private Region createAddBar() {
        var add = createAddButton();
        var sort = createSortButton();
        var batchMode = createBatchModeButton().build();
        var agentMode = createAgentModeButton().build();
        var identityMode = createIdentityModeButton();
        var hbox = new HBox(add, sort, batchMode, agentMode, identityMode);

        for (var square : List.of(sort, batchMode, agentMode, identityMode)) {
            square.minHeightProperty().bind(add.heightProperty());
            square.prefHeightProperty().bind(add.heightProperty());
            square.maxHeightProperty().bind(add.heightProperty());
            square.minWidthProperty().bind(add.heightProperty());
            square.prefWidthProperty().bind(add.heightProperty());
            square.maxWidthProperty().bind(add.heightProperty());
        }

        hbox.setSpacing(6);
        hbox.setAlignment(Pos.CENTER_LEFT);
        return hbox;
    }

    private Region createAddButton() {
        var menu = MenuHelper.createMenuButton();
        menu.setGraphic(new FontIcon("mdi2p-plus-thick"));
        menu.setOnShowing(event -> {
            menu.getItems().clear();
            StoreCreationMenu.addButtons(menu.getItems(), true);
            event.consume();
        });
        menu.textProperty().bind(AppI18n.observable("new"));
        menu.setAlignment(Pos.CENTER);
        menu.setTextAlignment(TextAlignment.CENTER);
        menu.setOpacity(0.85);
        menu.setMinWidth(Region.USE_PREF_SIZE);
        menu.getStyleClass().add("creation-menu");
        return menu;
    }

    private BaseRegionBuilder<?, ?> createBatchModeButton() {
        var batchMode = StoreViewState.get().getBatchMode();
        var b = new IconButtonComp("mdi2l-layers", () -> {
            batchMode.setValue(!batchMode.getValue());
        });
        b.describe(d -> d.nameKey("batchMode"));
        b.style("batch-mode-button");
        b.apply(struc -> {
            Listeners.subscribeWeak(struc, batchMode, (s, a) -> {
                s.pseudoClassStateChanged(PseudoClass.getPseudoClass("active"), a);
            });
            struc.getStyleClass().remove(Styles.FLAT);
        });
        return b;
    }

    private BaseRegionBuilder<?, ?> createAgentModeButton() {
        var agentMode = StoreViewState.get().getAgentMode();
        var b = new IconButtonComp("mdi2r-robot-outline", () -> {
            if (agentMode.getValue()) {
                agentMode.setValue(false);
                return;
            }

            if (AppPrefs.get().agent().getValue() == null) {
                AppPrefs.get().selectCategory("agent");
                return;
            }

            if (!AppCache.getBoolean("agentModeIntroShown", false)) {
                var modal = ModalOverlay.of(
                        "agentModeIntroTitle",
                        createIntroContent(
                                "agentModeIntroContent",
                                "agentModeIntroConnections",
                                "agentModeIntroBatch",
                                "agentModeIntroBrowser",
                                "agentModeIntroOtherActions",
                                "agentModeIntroHidden",
                                "agentModeIntroIdentity"));
                modal.addButton(ModalButton.ok(() -> agentMode.setValue(true)));
                modal.show();
                AppCache.update("agentModeIntroShown", true);
                return;
            }

            agentMode.setValue(true);
        });
        b.describe(d -> d.nameKey("agentMode"));
        b.style("batch-mode-button");
        b.apply(struc -> {
            Listeners.subscribeWeak(struc, agentMode, (s, a) -> {
                s.pseudoClassStateChanged(PseudoClass.getPseudoClass("active"), a);
            });
            struc.getStyleClass().remove(Styles.FLAT);
        });
        return b;
    }

    private BaseRegionBuilder<?, ?> createIntroContent(String contentKey, String... itemKeys) {
        var items = new VerticalComp(Stream.of(itemKeys)
                        .map(key -> {
                            var check = new LabelGraphic.NodeGraphic(() -> new FontIcon("mdi2c-circle-medium"));
                            return (BaseRegionBuilder<?, ?>) new LabelComp(
                                            AppI18n.observable(key), new ReadOnlyObjectWrapper<>(check))
                                    .apply(struc -> {
                                        struc.setGraphicTextGap(10);
                                        struc.setWrapText(true);
                                        struc.setAlignment(Pos.TOP_LEFT);
                                    });
                        })
                        .toList())
                .apply(struc -> struc.setSpacing(10));
        return new VerticalComp(List.of(
                        AppDialog.dialogTextKey(contentKey).prefWidth(700),
                        RegionBuilder.vspacer(14),
                        items))
                .prefWidth(700);
    }

    private Region createIdentityModeButton() {
        var identityMode = StoreViewState.get().getIdentityMode();
        var menu = MenuHelper.createMenuButton();
        menu.setGraphic(new FontIcon("mdi2a-account-switch-outline"));
        // The available modes can change, so build the items when the menu is opened
        menu.setOnShowing(e -> {
            menu.getItems().clear();
            var toggleGroup = new ToggleGroup();
            for (var mode : IdentityMode.getAll()) {
                var item = new RadioMenuItem(null, new FontIcon(mode.getIcon()));
                item.textProperty().bind(mode.getDisplayName());
                item.setToggleGroup(toggleGroup);
                item.setSelected(mode.getId().equals(identityMode.getValue().getId()));
                item.setOnAction(event -> {
                    identityMode.setValue(mode);
                    if (!mode.equals(IdentityMode.DEFAULT)) {
                        showModeIdentityCreationIfMissing();
                    }
                });
                menu.getItems().add(item);
            }

            var add = new MenuItem(null, new FontIcon("mdi2a-account-plus"));
            add.textProperty().bind(AppI18n.observable("addIdentityMode"));
            add.setOnAction(event -> AppPrefs.get().selectCategory("identities"));
            menu.getItems().addAll(new SeparatorMenuItem(), add);
            e.consume();
        });
        menu.getStyleClass().addAll("sort-menu-button", Tweaks.NO_ARROW);

        // Switching modes is pointless with only the default mode available
        var prefs = AppPrefs.get();
        var multiple = Bindings.createBooleanBinding(
                () -> IdentityMode.getAll().size() > 1, prefs.identityModes(), prefs.agent());
        menu.visibleProperty().bind(multiple);
        menu.managedProperty().bind(multiple);
        return RegionBuilder.of(() -> menu)
                .describe(d -> d.name(identityMode.flatMap(m -> m.getDisplayName()
                                .flatMap(name -> AppI18n.observable("identityModeButton", name)))))
                .build();
    }

    private void showModeIdentityCreationIfMissing() {
        var provider = DataStoreProvider.byId("modeIdentity").orElse(null);
        if (provider == null || !provider.allowCreation()) {
            return;
        }

        var exists = DataStorage.get().getStoreEntries().stream()
                .anyMatch(e -> provider.equals(e.getProvider()));
        if (exists) {
            return;
        }

        if (!AppCache.getBoolean("identityModeIntroShown", false)) {
            var items = new ArrayList<>(List.of(
                    "identityModeIntroIdentity", "identityModeIntroSwitch", "identityModeIntroExamples"));
            if (AppPrefs.get().agent().getValue() != null) {
                items.add("identityModeIntroAgent");
            }
            items.add("identityModeIntroCreate");
            var modal = ModalOverlay.of(
                    "identityModeIntroTitle",
                    createIntroContent("identityModeIntroContent", items.toArray(String[]::new)));
            modal.addButton(ModalButton.ok(
                    () -> {
                        StoreViewState.get().selectCategoryIntoViewIfNeeded(StoreViewState.get().getAllIdentitiesCategory());
                        StoreCreationDialog.showCreation(provider, DataStoreCreationCategory.IDENTITY);
                    }));
            modal.show();
            AppCache.update("identityModeIntroShown", true);
            return;
        }

        StoreCreationDialog.showCreation(provider, DataStoreCreationCategory.IDENTITY);
    }

    private Region createSortButton() {
        var sortMode = StoreViewState.get().getSortMode();
        var menu = MenuHelper.createMenuButton();
        menu.graphicProperty()
                .bind(BindingsHelper.map(
                        sortMode, m -> SortGroup.of(m).icon(m).createGraphicNode()));
        var toggleGroup = new ToggleGroup();
        for (var group : SortGroup.values()) {
            var item = new RadioMenuItem();
            item.getStyleClass().add("sort-menu-item");
            item.textProperty().bind(AppI18n.observable(group.nameKey));
            item.graphicProperty()
                    .bind(BindingsHelper.map(
                            sortMode,
                            m -> group.icon(SortGroup.of(m) == group ? m : null).createGraphicNode()));
            item.setToggleGroup(toggleGroup);
            item.setUserData(group);
            item.setOnAction(e -> group.select(sortMode));
            menu.getItems().add(item);
        }
        Listeners.subscribeWeak(toggleGroup, sortMode, (tg, m) -> {
            var active = SortGroup.of(m);
            tg.getToggles().forEach(t -> t.setSelected(t.getUserData() == active));
        });
        menu.getStyleClass().addAll("sort-menu-button", Tweaks.NO_ARROW);
        return RegionBuilder.of(() -> menu)
                .describe(d -> d.name(BindingsHelper.flatMapNullable(
                        sortMode, m -> AppI18n.observable(SortGroup.of(m).nameKey))))
                .build();
    }

    private enum SortGroup {
        MANUAL(
                "sortManually",
                StoreSectionSortMode.INDEX_ASC,
                StoreSectionSortMode.INDEX_DESC,
                StoreSectionSortMode.INDEX_DESC,
                "mdi2s-sort-descending",
                "mdi2s-sort-ascending",
                "mdi2s-sort-ascending"),
        LAST_USED(
                "sortLastUsed",
                StoreSectionSortMode.DATE_ASC,
                StoreSectionSortMode.DATE_DESC,
                StoreSectionSortMode.DATE_ASC,
                "mdi2s-sort-clock-ascending-outline",
                "mdi2s-sort-clock-descending-outline",
                "mdi2s-sort-clock-ascending-outline"),
        ALPHABETICAL(
                "sortAlphabetical",
                StoreSectionSortMode.ALPHABETICAL_ASC,
                StoreSectionSortMode.ALPHABETICAL_DESC,
                StoreSectionSortMode.ALPHABETICAL_DESC,
                "mdi2o-order-alphabetical-descending",
                "mdi2o-order-alphabetical-ascending",
                "mdi2o-order-alphabetical-ascending");

        private final String nameKey;
        private final StoreSectionSortMode asc;
        private final StoreSectionSortMode desc;
        private final StoreSectionSortMode initial;
        private final String ascIcon;
        private final String descIcon;
        private final String defaultIcon;

        SortGroup(
                String nameKey,
                StoreSectionSortMode asc,
                StoreSectionSortMode desc,
                StoreSectionSortMode initial,
                String ascIcon,
                String descIcon,
                String defaultIcon) {
            this.nameKey = nameKey;
            this.asc = asc;
            this.desc = desc;
            this.initial = initial;
            this.ascIcon = ascIcon;
            this.descIcon = descIcon;
            this.defaultIcon = defaultIcon;
        }

        static SortGroup of(StoreSectionSortMode mode) {
            for (var g : values()) {
                if (g.asc == mode || g.desc == mode) {
                    return g;
                }
            }
            return MANUAL;
        }

        LabelGraphic icon(StoreSectionSortMode mode) {
            return new LabelGraphic.IconGraphic(mode == asc ? ascIcon : mode == desc ? descIcon : defaultIcon);
        }

        void select(Property<StoreSectionSortMode> sortMode) {
            var current = sortMode.getValue();
            sortMode.setValue(current == asc ? desc : current == desc ? asc : initial);
        }
    }

    @Override
    public Region createSimple() {
        var addBar = createAddBar();
        addBar.setMaxWidth(Region.USE_PREF_SIZE);
        var headerBar = createHeaderBar();
        // Align the right side of the header with the end of the buttons below, but don't cut off the header
        headerBar.setMinWidth(Region.USE_PREF_SIZE);
        headerBar.maxWidthProperty().bind(addBar.widthProperty());
        var bar = new VBox(headerBar, addBar);
        bar.setFillWidth(true);
        bar.getStyleClass().add("bar");
        bar.getStyleClass().add("store-header-bar");
        return bar;
    }
}
