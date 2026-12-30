package io.xpipe.app.hub.list;

import io.xpipe.app.action.ActionProvider;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.hub.action.BatchHubProvider;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;

import io.xpipe.app.util.ContextMenuWrapper;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.layout.Region;

import atlantafx.base.theme.Styles;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class StoreEntryListBatchBarComp extends SimpleRegionBuilder {

    private final BooleanProperty expanded;

    public StoreEntryListBatchBarComp(BooleanProperty expanded) {
        this.expanded = expanded;
    }

    @Override
    protected Region createSimple() {
        var checkbox = new StoreEntryBatchSelectComp(StoreViewState.get().getCurrentTopLevelSection());
        var l = new LabelComp(Bindings.createStringBinding(
                () -> {
                    return AppI18n.get(
                            "connectionsSelected",
                            StoreViewState.get()
                                    .getEffectiveBatchModeSelection()
                                    .getList()
                                    .size());
                },
                StoreViewState.get().getEffectiveBatchModeSelection().getList(),
                AppI18n.activeLanguage()));
        l.minWidth(Region.USE_PREF_SIZE);
        l.apply(struc -> {
            struc.setAlignment(Pos.CENTER);
        });

        var actionsEmpty = new SimpleBooleanProperty();
        var actionsIncompatible = new SimpleBooleanProperty();
        var actionsList = DerivedObservableList.<BaseRegionBuilder<?, ?>>arrayList(true);
        var selection = StoreViewState.get().getBatchModeSelection().getList();
        var buttonCache = new HashMap<Map.Entry<ActionProvider, Boolean>, BaseRegionBuilder<?, ?>>();
        Runnable updateActions = () -> {
            var providers = getCompatibleActionProviders();
            var buttons = new ArrayList<BaseRegionBuilder<?, ?>>();
            for (var p : providers) {
                // Whether a button opens a menu is decided on build and depends on the selection
                var key = Map.entry(p, hasBatchChildren(p));
                buttons.add(buttonCache.computeIfAbsent(key, k -> buildButton(p)));
            }
            actionsList.setContent(buttons);

            if (selection.size() > 0) {
                var clazz = selection.getFirst().getStore().getValue().getClass();
                var same = selection.stream()
                        .allMatch(wrapper -> wrapper.getEntry().getStore().getClass().equals(clazz));
                actionsIncompatible.set(providers.isEmpty() && !same);
                actionsEmpty.set(providers.isEmpty() && same);
            } else {
                actionsIncompatible.set(false);
                actionsEmpty.set(true);
            }
        };
        selection.addListener((ListChangeListener<? super StoreEntryWrapper>) c -> updateActions.run());
        // Some actions are only available in agent mode
        StoreViewState.get().getAgentMode().addListener((observable, oldValue, newValue) -> updateActions.run());
        updateActions.run();
        var actions = new FlowComp(actionsList.getList());
        actions.gap(2, 2);
        actions.apply(struc -> {
            struc.setPadding(new Insets(4, 0, 4, 0));
            struc.setAlignment(Pos.CENTER);
            // Together with the bar border, this results in a bar height of at least 40
            struc.setMinHeight(38);
        });

        var selectionEmpty = Bindings.isEmpty(StoreViewState.get().getBatchModeSelection().getList());
        var deleteSeparator = RegionBuilder.vseparator();
        deleteSeparator.hide(selectionEmpty);
        var delete = buildDeleteButton();
        delete.hide(selectionEmpty);

        var emptyIndicator = new LabelComp(Bindings.createStringBinding(
                () -> {
                    return actionsIncompatible.get()
                            ? AppI18n.get("batchActionsIncompatible")
                            : AppI18n.get("batchActionsEmpty");
                },
                actionsEmpty,
                actionsIncompatible,
                AppI18n.activeLanguage()));
        emptyIndicator.show(actionsIncompatible.or(actionsEmpty));
        emptyIndicator.minWidth(Region.USE_PREF_SIZE);

        var close = new IconButtonComp("mdi2c-close", () -> {
            StoreViewState.get().getBatchMode().setValue(false);
        });
        close.describe(d -> d.nameKey("close"));
        close.apply(struc -> {
            struc.getStyleClass().remove(Styles.FLAT);
            struc.minWidthProperty().bind(struc.heightProperty());
            struc.prefWidthProperty().bind(struc.heightProperty());
            struc.maxWidthProperty().bind(struc.heightProperty());
        });

        var toggleExpand = new IconButtonComp("mdi2a-arrow-expand-horizontal", () -> {
            expanded.set(!expanded.get());
        });
        toggleExpand.describe(d -> d.expandName(expanded));
        toggleExpand.hide(Bindings.isEmpty(
                StoreViewState.get().getEffectiveBatchModeSelection().getList()));
        toggleExpand.apply(struc -> {
            struc.getStyleClass().remove(Styles.FLAT);
            struc.minWidthProperty().bind(struc.heightProperty());
            struc.prefWidthProperty().bind(struc.heightProperty());
            struc.maxWidthProperty().bind(struc.heightProperty());
        });

        var bar = new HorizontalComp(List.of(
                checkbox,
                RegionBuilder.hspacer(12),
                l,
                RegionBuilder.hspacer(20),
                emptyIndicator,
                actions.hgrow(),
                deleteSeparator,
                delete,
                RegionBuilder.hspacer(20),
                toggleExpand,
                close));
        bar.apply(struc -> {
            struc.setFillHeight(true);
            struc.setAlignment(Pos.CENTER_LEFT);
            // The parent shrinks all children to their min height when space is limited
            struc.setMinHeight(Region.USE_PREF_SIZE);
        });
        bar.style("bar");
        bar.style("store-entry-list-status-bar");
        return bar.build();
    }

    private List<ActionProvider> getCompatibleActionProviders() {
        var l = StoreViewState.get().getEffectiveBatchModeSelection().getList();
        if (l.isEmpty()) {
            return List.of();
        }

        var all = new ArrayList<>(ActionProvider.ALL);
        for (StoreEntryWrapper w : l) {
            var actions = ActionProvider.ALL.stream()
                    .filter(actionProvider -> {
                        var s = actionProvider instanceof BatchHubProvider<?> b ? b : null;
                        if (s == null || !s.isAvailable()) {
                            return false;
                        }

                        if (!s.getApplicableClass()
                                .isAssignableFrom(w.getStore().getValue().getClass())) {
                            return false;
                        }

                        if (!w.getEntry().getValidity().isUsable() && s.requiresValidStore()) {
                            return false;
                        }

                        if (!s.isApplicable(w.getEntry().ref())) {
                            return false;
                        }

                        return true;
                    })
                    .toList();
            all.removeIf(actionProvider -> !actions.contains(actionProvider));
        }
        return all;
    }

    @SuppressWarnings("unchecked")
    private <T extends DataStore> boolean hasBatchChildren(ActionProvider p) {
        var refs = StoreViewState.get().getEffectiveBatchModeSelection().getList().stream()
                .map(w -> w.getEntry().<T>ref())
                .toList();
        return !((BatchHubProvider<T>) p).getChildren(refs).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private <T extends DataStore> BaseRegionBuilder<?, ?> buildButton(ActionProvider p) {
        BatchHubProvider<T> s = (BatchHubProvider<T>) p;
        if (s == null) {
            return RegionBuilder.empty();
        }

        var childrenRefs = StoreViewState.get()
                .getEffectiveBatchModeSelection()
                .mapped(storeEntryWrapper -> storeEntryWrapper.getEntry().<T>ref());
        var batchActions = s.getChildren(childrenRefs.getList());
        var name = Bindings.createStringBinding(
                () -> {
                    return expanded.get() ? s.getName().getValue() : null;
                },
                expanded,
                s.getName());
        var button = new ButtonComp(name, s.getIcon(), null);
        if (batchActions.size() == 0) {
            button.apply(struc -> {
                struc.setOnAction(e -> {
                    runActions(s);
                    e.consume();
                });
            });
        }
        button.describe(d -> d.name(s.getName()));

        button.disable(Bindings.createBooleanBinding(
                () -> {
                    return childrenRefs.getList().stream().anyMatch(ref -> !s.isActive(ref));
                },
                childrenRefs.getList(),
                StoreViewState.get().getAgentMode()));

        if (batchActions.size() > 0) {
            var cm = new ContextMenuWrapper(() -> {
                var c = new ContextMenu();
                s.getChildren(childrenRefs.getList()).forEach(childProvider -> {
                    var menu = buildMenuItemForAction(childrenRefs.getList(), childProvider);
                    c.getItems().add(menu);
                });
                return c;
            });
            button.apply(struc -> {
                cm.installOnButton(struc);
            });
        }
        return button;
    }

    private BaseRegionBuilder<?, ?> buildDeleteButton() {
        var i18n = AppI18n.observable("delete");
        var name = Bindings.createStringBinding(
                () -> {
                    return expanded.get() ? i18n.getValue() : null;
                },
                expanded,
                i18n);
        var button = new ButtonComp(
                name, new ReadOnlyObjectWrapper<>(new LabelGraphic.IconGraphic("mdal-delete_outline")), () -> {
                    var confirm = AppDialog.confirm("confirmDeletion");
                    if (!confirm) {
                        return;
                    }

                    var selection = StoreViewState.get().getBatchModeSelection().getList();
                    for (StoreEntryWrapper w : selection) {
                        w.delete(false);
                    }
                });
        button.describe(d -> d.name(i18n));
        return button;
    }

    @SuppressWarnings("unchecked")
    private <T extends DataStore> MenuItem buildMenuItemForAction(List<DataStoreEntryRef<T>> batch, ActionProvider a) {
        BatchHubProvider<T> s = (BatchHubProvider<T>) a;
        var name = s.getName();
        var icon = s.getIcon();
        var children = s.getChildren(batch);
        if (children.size() > 0) {
            var menu = new Menu();
            menu.textProperty().bind(name);
            menu.setGraphic(icon.createGraphicNode());
            var items = children.stream()
                    .filter(actionProvider -> actionProvider instanceof BatchHubProvider<?>)
                    .map(c -> buildMenuItemForAction(batch, c))
                    .toList();
            menu.getItems().addAll(items);
            return menu;
        } else {
            var item = new MenuItem();
            item.textProperty().bind(name);
            item.setGraphic(icon.createGraphicNode());
            item.setOnAction(event -> {
                runActions(s);
                event.consume();
                if (event.getTarget() instanceof Menu m) {
                    m.getParentPopup().hide();
                }
            });
            return item;
        }
    }

    @SuppressWarnings("unchecked")
    private <T extends DataStore> void runActions(BatchHubProvider<?> s) {
        var l = new ArrayList<>(
                StoreViewState.get().getEffectiveBatchModeSelection().getList());
        var mapped = l.stream().map(w -> w.getEntry().<T>ref()).toList();
        ((BatchHubProvider<T>) s).execute(mapped);
    }
}
