package io.xpipe.app.hub.entry;

import io.xpipe.app.action.ActionProvider;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.RegionDescriptor;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.*;
import io.xpipe.app.hub.action.HubBranchProvider;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.HubMenuItemProvider;
import io.xpipe.app.hub.action.StoreActionCategory;
import io.xpipe.app.hub.list.StoreEntryBatchSelectComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.hub.section.StoreSection;
import io.xpipe.app.platform.*;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreColor;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.util.*;

import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableDoubleValue;
import javafx.beans.value.ObservableObjectValue;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;

import atlantafx.base.controls.Spacer;
import atlantafx.base.layout.InputGroup;
import atlantafx.base.theme.Styles;
import lombok.Getter;
import org.int4.fx.builders.common.AbstractRegionBuilder;
import org.kordamp.ikonli.javafx.FontIcon;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public abstract class StoreEntryComp extends SimpleRegionBuilder {

    public static final PseudoClass FAILED = PseudoClass.getPseudoClass("failed");
    public static final PseudoClass INCOMPLETE = PseudoClass.getPseudoClass("incomplete");
    public static final ObservableDoubleValue INFO_WIDTH = Bindings.createDoubleBinding(
            () -> {
                var w = App.getApp().getStage().getWidth();
                if (w > 1400) {
                    return (w / 1.8) - 100;
                } else if (w >= 1000) {
                    return (w / 2.0) - 100;
                } else {
                    return (w / 1.7) - 50;
                }
            },
            App.getApp().getStage().widthProperty());

    private static String DEFAULT_NOTES = null;
    protected final StoreSection section;
    protected final BaseRegionBuilder<?, ?> content;

    @Getter
    protected final ContextMenuWrapper contextMenu = new ContextMenuWrapper(() -> createContextMenu());

    public StoreEntryComp(StoreSection section, BaseRegionBuilder<?, ?> content) {
        this.section = section;
        this.content = content;
    }

    public static StoreEntryComp create(StoreSection section, BaseRegionBuilder<?, ?> content, boolean preferLarge) {
        var forceCondensed = AppPrefs.get() != null
                && AppPrefs.get().condenseConnectionDisplay().get();
        if (!preferLarge || forceCondensed) {
            return new DenseStoreEntryComp(section, content);
        } else {
            return new StandardStoreEntryComp(section, content);
        }
    }

    public static StoreEntryComp of(StoreSection e) {
        var prov = e.getWrapper().getEntry().getProvider();
        if (prov != null) {
            return prov.customEntryComp(e, e.getDepth() == 1);
        } else {
            var forceCondensed = AppPrefs.get() != null
                    && AppPrefs.get().condenseConnectionDisplay().get();
            return forceCondensed ? new DenseStoreEntryComp(e, null) : new StandardStoreEntryComp(e, null);
        }
    }

    private static String getDefaultNotes() {
        var prefs = AppPrefs.get().notesTemplate().getValue();
        if (prefs != null) {
            return prefs;
        }

        if (DEFAULT_NOTES == null) {
            AppResources.with(AppResources.MAIN_MODULE, "misc/notes_default.md", f -> {
                DEFAULT_NOTES = Files.readString(f);
            });
        }
        return DEFAULT_NOTES;
    }

    public StoreEntryWrapper getWrapper() {
        return section.getWrapper();
    }

    public abstract boolean isFullSize();

    public abstract int getHeight();

    @Override
    protected final Region createSimple() {
        var loading = new LoadingOverlayComp(
                RegionBuilder.of(() -> createEntryRegion()), getWrapper().getEffectiveBusy(), false);
        return loading.build();
    }

    private Region createEntryRegion() {
        var r = createContent();

        r.getStyleClass().add("store-entry-comp");
        r.setPadding(Insets.EMPTY);
        r.setMaxWidth(10000);
        r.setFocusTraversable(true);
        RegionDescriptor.builder()
                .name(createAccessibleName())
                .description(getWrapper().getShownDescription())
                .showTooltips(false)
                .build()
                .apply(r);

        r.setOnMouseClicked(mouseEvent -> {
            if (mouseEvent.getButton() != MouseButton.PRIMARY) {
                return;
            }

            var count = AppPrefs.get().requireDoubleClickForConnections().get() ? 2 : 1;
            if (mouseEvent.getClickCount() != count) {
                return;
            }

            var inBatch = StoreViewState.get().getBatchMode().get() && mouseEvent.getX() <= 35;
            if (inBatch) {
                return;
            }

            ThreadHelper.runFailableAsync(() -> {
                getWrapper().executeDefaultAction();
            });
            mouseEvent.consume();
        });

        contextMenu.installOnRequest(r);

        if (OsType.ofLocal() != OsType.WINDOWS) {
            AppFontSizes.base(r);
        } else {
            AppFontSizes.xl(r);
        }
        return r;
    }

    protected abstract Region createContent();

    private ObservableValue<String> createAccessibleName() {
        var w = getWrapper();
        return Bindings.createStringBinding(
                () -> {
                    var name = w.getShownName().getValue();
                    var validity = w.getValidity().getValue();
                    var stateKey = w.getEffectiveBusy().get()
                            ? "loading"
                            : validity == DataStoreEntry.Validity.LOAD_FAILED
                                    ? "failedToLoad"
                                    : validity == DataStoreEntry.Validity.INCOMPLETE ? "incomplete" : null;
                    return stateKey != null ? name + ", " + AppI18n.get(stateKey) : name;
                },
                w.getShownName(),
                w.getValidity(),
                w.getEffectiveBusy(),
                AppI18n.activeLanguage());
    }

    protected void applyState(Node node) {
        Listeners.subscribeWeak(node, getWrapper().getValidity(), (n, val) -> {
            switch (val) {
                case LOAD_FAILED -> {
                    n.pseudoClassStateChanged(FAILED, true);
                    n.pseudoClassStateChanged(INCOMPLETE, false);
                }
                case INCOMPLETE -> {
                    n.pseudoClassStateChanged(FAILED, false);
                    n.pseudoClassStateChanged(INCOMPLETE, true);
                }
                default -> {
                    n.pseudoClassStateChanged(FAILED, false);
                    n.pseudoClassStateChanged(INCOMPLETE, false);
                }
            }
        });
    }

    protected GridPane createGrid(ColumnConstraints infoCC, Region controls) {
        // Computed within the layout pass, a binding to the controls width would only apply one frame later
        return new GridPane() {
            @Override
            protected void layoutChildren() {
                var width = getWrapper().getShownInformation().getValue() != null
                        ? Math.max(0.0, INFO_WIDTH.get() - controls.prefWidth(-1))
                        : 0.0;
                infoCC.setPrefWidth(width);
                super.layoutChildren();
            }
        };
    }

    protected BaseRegionBuilder<?, ?> createInformation() {
        var shown = Bindings.createObjectBinding(
                () -> {
                    var info = getWrapper().getShownInformation().getValue();
                    return info;
                },
                getWrapper().getShownInformation());
        var info = new StoreEntryInformationComp(getWrapper(), shown);
        return info;
    }

    protected BaseRegionBuilder<?, ?> createName() {
        var prop = new SimpleStringProperty();
        var reverting = new AtomicBoolean();
        Listeners.subscribeWeak(prop, getWrapper().getShownName(), (p, v) -> p.setValue(v));
        prop.addListener((observable, oldValue, newValue) -> {
            if (AppPrefs.get().censorMode().get() || reverting.get()) {
                return;
            }

            rename(newValue, () -> {
                reverting.set(true);
                prop.setValue(getWrapper().getShownName().getValue());
                reverting.set(false);
            });
        });
        var name = new LazyTextFieldComp(prop);
        name.style("name");
        name.applyStructure(struc -> {
            Listeners.triggerWeak(getWrapper().getRenameTrigger(), struc, s -> {
                s.getPane().requestFocus();
                s.getTextField().selectAll();
            });
        });
        return name;
    }

    protected HBox createNameBox(Region name, boolean scopeIcon) {
        var box = new HBox(name, new Spacer(2, Orientation.HORIZONTAL), createTags().build());
        box.setSpacing(4);
        box.setAlignment(Pos.CENTER_LEFT);

        var optional = new ArrayList<Node>();
        addOptional(box, optional, showOrderIndex(), () -> createOrderIndex().build());
        addOptional(box, optional, getWrapper().getSessionActive(), () -> new StoreActiveComp(getWrapper()).build());
        addOptional(box, optional, getWrapper().getTemplate(), () -> createTemplateIcon().build());
        if (scopeIcon) {
            addOptional(
                    box, optional, getWrapper().getAccessScopeRestricted(), () -> createScopeIcon().build());
        }
        addOptional(box, optional, getWrapper().getPinToTop(), () -> createPinIcon().build());
        addOptional(
                box, optional, getWrapper().getNotes().isNotNull(), () -> new StoreNotesComp(getWrapper()).build());
        return box;
    }

    // Most entries never show these nodes, so they are only created once they are needed
    private void addOptional(HBox box, List<Node> optional, ObservableValue<Boolean> needed, Supplier<Region> node) {
        var fixed = box.getChildren().size();
        var index = optional.size();
        optional.add(null);
        Listeners.attachWithScene(box, needed, v -> {
            if (!v) {
                return;
            }

            PlatformThread.runLaterIfNeeded(() -> {
                if (optional.get(index) != null) {
                    return;
                }

                var created = node.get();
                optional.set(index, created);
                var before = optional.subList(0, index).stream()
                        .filter(Objects::nonNull)
                        .count();
                box.getChildren().add(fixed + (int) before, created);
            });
        });
    }

    private void rename(String newName, Runnable revert) {
        if (Objects.equals(newName, getWrapper().getName().getValue())) {
            return;
        }

        if (newName == null) {
            revert.run();
            return;
        }

        if (!DataStorage.get().requiresChangeConfirmation(getWrapper().getEntry())) {
            getWrapper().getName().setValue(newName);
            return;
        }

        ThreadHelper.runAsync(() -> {
            var confirmed = StoreChangeConfirmation.confirmRename(getWrapper().getEntry(), newName);
            PlatformThread.runLaterIfNeeded(() -> {
                if (confirmed) {
                    getWrapper().getName().setValue(newName);
                } else {
                    revert.run();
                }
            });
        });
    }

    private BaseRegionBuilder<?, ?> createTag(ObservableObjectValue<String> val) {
        var tagsLabel = new LabelComp(val);
        tagsLabel.minWidth(Region.USE_PREF_SIZE);
        tagsLabel.style("store-entry-tag");
        tagsLabel.fontXs();
        tagsLabel.apply(struc -> struc.setOpacity(0.85));
        tagsLabel.hide(Bindings.isNull(val));
        tagsLabel.apply(struc -> struc.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.SECONDARY) {
                getWrapper().toggleTag(val.get());
            }
            event.consume();
        }));
        return tagsLabel;
    }

    protected BaseRegionBuilder<?, ?> createTags() {
        var l = FXCollections.<BaseRegionBuilder<?, ?>>observableArrayList();
        // The tag comps reference this comp, so only the list can serve as the weak owner
        Listeners.subscribeListWeak(l, this, getWrapper().getTags(), (list, comp, tags) -> {
            list.clear();
            for (String tag : tags) {
                list.add(comp.createTag(new ReadOnlyStringWrapper(tag)));
            }
        });
        return new HorizontalComp(l).spacing(4);
    }

    protected BaseRegionBuilder<?, ?> createOrderIndex() {
        var prop = new SimpleStringProperty();
        Listeners.subscribeWeak(prop, getWrapper().getOrderIndex(), (p, number) -> {
            p.set(number.toString());
        });
        var tag = createTag(prop);
        tag.show(showOrderIndex());
        return tag;
    }

    private ObservableValue<Boolean> showOrderIndex() {
        var p = AppPrefs.get();
        return Bindings.createBooleanBinding(
                () -> {
                    return p.developerMode().getValue()
                            && p.developerShowOrderIndices().get();
                },
                p.developerShowOrderIndices(),
                p.developerMode());
    }

    protected BaseRegionBuilder<?, ?> createScopeIcon() {
        var button = new IconButtonComp("mdi2a-account");
        button.style("user-icon");

        var identity = getWrapper().getEntry().getProvider() != null
                && getWrapper().getEntry().getProvider().getCreationCategory() == DataStoreCreationCategory.IDENTITY;
        var text = Bindings.createStringBinding(() -> {
            var list = getWrapper().getAccessScope().getValue().getPrincipals().stream()
                    .map(p -> "- " + p.getName())
                    .collect(Collectors.joining("\n"));
            return AppI18n.get(identity ? "restrictedIdentity" : "restrictedConnection", list);
        }, getWrapper().getAccessScope(), AppI18n.activeLanguage());

        button.describe(
                d -> d.name(text));
        button.fontBase();
        button.hide(Bindings.not(getWrapper().getAccessScopeRestricted()).or(AppSizeBreakpoints.compactMode()));
        button.apply(struc -> struc.setOpacity(0.85));
        return button;
    }

    protected BaseRegionBuilder<?, ?> createTemplateIcon() {
        var button = new IconButtonComp("mdal-content_copy");
        button.disable();
        button.style("template-icon");
        button.describe(d -> d.nameKey("template"));
        button.fontBase();
        button.hide(Bindings.not(getWrapper().getTemplate()).or(AppSizeBreakpoints.compactMode()));
        button.apply(struc -> struc.setOpacity(0.85));
        return button;
    }

    protected BaseRegionBuilder<?, ?> createPinIcon() {
        var button = new IconButtonComp("mdi2p-pin-outline");
        button.disable(new ReadOnlyBooleanWrapper(true));
        button.describe(d -> d.nameKey("pinned"));
        button.apply(struc -> {
            AppFontSizes.xs(struc);
            struc.setOpacity(1.0);
        });
        button.hide(Bindings.not(getWrapper().getPinToTop()).or(AppSizeBreakpoints.portraitMode()));
        button.apply(struc -> struc.setOpacity(0.85));
        return button;
    }

    protected BaseRegionBuilder<?, ?> createIcon(int w, int h, Consumer<Node> fontSize) {
        var icon = new StoreEntryIconComp(getWrapper(), w, h);
        icon.apply(struc -> {
            struc.opacityProperty()
                    .bind(Bindings.createDoubleBinding(
                            () -> {
                                if (!getWrapper().getValidity().getValue().isUsable()) {
                                    return 0.5;
                                }

                                return !getWrapper().getEffectiveBusy().get() ? 1.0 : 0.15;
                            },
                            getWrapper().getValidity(),
                            getWrapper().getEffectiveBusy()));
        });
        var loading = new LoadingIconComp(getWrapper().getEffectiveBusy(), fontSize);
        loading.prefWidth(w);
        loading.prefHeight(h);
        var stack = new StackComp(List.<AbstractRegionBuilder<?, ?>>of(icon));
        stack.apply(struc -> {
            var added = new AtomicBoolean();
            // Only created once the entry is busy for the first time
            Listeners.attachWithScene(struc, getWrapper().getEffectiveBusy(), busy -> {
                if (busy && added.compareAndSet(false, true)) {
                    PlatformThread.runLaterIfNeeded(() -> {
                        struc.getChildren().add(loading.build());
                    });
                }
            });
        });
        return stack;
    }

    protected Region createButtonBar() {
        var list = DerivedObservableList.wrap(getWrapper().getMajorActionProviders(), false);
        var buttons = list.mapped(actionProvider -> {
                    var button = buildButton(actionProvider);
                    return button.build();
                })
                .filtered(region -> region != null)
                .getList();

        var ig = new InputGroup();
        var settingsButton = createSettingsButton().build();
        var children = DerivedObservableList.wrap(ig.getChildren(), true);
        Runnable update = () -> {
            var l = new ArrayList<Node>(buttons);
            l.add(settingsButton);
            l.forEach(o -> o.getStyleClass().remove(Styles.FLAT));
            // Only add and remove the changed buttons, re-adding all of them would require matching their styles again
            children.setContent(l);
        };
        buttons.subscribe(update);
        BindingsHelper.preserve(ig, buttons);
        update.run();
        ig.setAlignment(Pos.CENTER_RIGHT);
        ig.getStyleClass().add("button-bar");
        AppFontSizes.base(ig);
        return ig;
    }

    private BaseRegionBuilder<?, ?> buildButton(HubMenuItemProvider<?> p) {
        var leaf = p instanceof HubLeafProvider<?> l ? l : null;
        var branch = p instanceof HubBranchProvider<?> b ? b : null;
        var button = new IconButtonComp(
                p.getIcon(getWrapper().getEntry().ref()),
                leaf != null
                        ? () -> {
                            leaf.execute(getWrapper().getEntry().ref());
                        }
                        : null);
        if (branch != null) {
            var buttonCm = new ContextMenuWrapper(() -> {
                var cm = new ContextMenu();
                var children = branch
                        .getChildren(getWrapper().getEntry().ref())
                        .stream()
                        .filter(hubMenuItemProvider -> {
                            return hubMenuItemProvider.isApplicable(
                                    getWrapper().getEntry().ref());
                        })
                        .toList();
                var cats = Arrays.stream(StoreActionCategory.values())
                        .collect(Collectors.toCollection(ArrayList::new));
                cats.addFirst(null);
                for (var cat : cats) {
                    var catChildren = children.stream()
                            .filter(actionProvider -> actionProvider.getCategory() == cat)
                            .toList();
                    if (catChildren.isEmpty()) {
                        continue;
                    }

                    catChildren.forEach(childProvider -> {
                        var menu = buildMenuItemForAction(getWrapper(), childProvider);
                        if (menu != null) {
                            cm.getItems().add(menu);
                        }
                    });
                    cm.getItems().add(new SeparatorMenuItem());
                }

                if (cm.getItems().getLast() instanceof SeparatorMenuItem) {
                    cm.getItems().removeLast();
                }

                return cm;
            });
            button.apply(struc -> buttonCm.installOnButton(struc));
        }
        button.describe(d -> d.name(p.getName(getWrapper().getEntry().ref())));
        return button;
    }

    protected BaseRegionBuilder<?, ?> createSettingsButton() {
        var settingsButton = new IconButtonComp("mdi2d-dots-horizontal-circle-outline", null);
        settingsButton.style("settings");
        settingsButton.describe(d -> d.nameKey("more"));
        settingsButton.apply(struc -> {
            contextMenu.installOnButton(struc);
        });
        return settingsButton;
    }

    protected BaseRegionBuilder<?, ?> createBatchSelection() {
        var c = new StoreEntryBatchSelectComp(section);
        c.hide(StoreViewState.get().getBatchMode().not());
        return c;
    }

    protected void addBatchSelection(GridPane grid, int hiddenWidth) {
        grid.getColumnConstraints().add(new ColumnConstraints(25));
        var added = new boolean[1];
        Listeners.attachWithScene(grid, StoreViewState.get().getBatchMode(), batch -> {
            // Only created once the batch mode is used for the first time
            if (batch && !added[0]) {
                added[0] = true;
                var selection = createBatchSelection().build();
                GridPane.setConstraints(selection, 0, 0, 1, 2);
                grid.getChildren().addFirst(selection);
            }
            grid.getColumnConstraints().set(0, new ColumnConstraints(batch ? 25 : hiddenWidth));
        });
    }

    protected ContextMenu createContextMenu() {
        var contextMenu = new ContextMenu();

        var cats = Arrays.stream(StoreActionCategory.values()).collect(Collectors.toCollection(ArrayList::new));
        cats.addFirst(null);
        for (var cat : cats) {
            var items = new ArrayList<MenuItem>();

            for (var p : getWrapper().getMinorActionProviders()) {
                var item = buildMenuItemForAction(getWrapper(), p);
                if (item == null || p.getCategory() != cat) {
                    continue;
                }

                items.add(item);
            }

            if (cat == StoreActionCategory.CONFIGURATION
                    && getWrapper().getEntry().getValidity() != DataStoreEntry.Validity.LOAD_FAILED) {
                var rename = new MenuItem(AppI18n.get("rename"), new FontIcon("mdal-edit"));
                rename.setAccelerator(switch (OsType.ofLocal()) {
                    case OsType.Linux ignored -> new KeyCodeCombination(KeyCode.F2);
                    case OsType.MacOs ignored -> new KeyCodeCombination(KeyCode.ENTER);
                    case OsType.Windows ignored -> new KeyCodeCombination(KeyCode.F2);
                });
                rename.setOnAction(event -> {
                    getWrapper().getRenameTrigger().trigger();
                    event.consume();
                });
                items.add(items.size(), rename);

                var notes = new MenuItem(AppI18n.get("addNotes"), new FontIcon("mdi2c-comment-text-outline"));
                notes.setOnAction(event -> {
                    StoreNotesComp.showDialog(getWrapper(), getDefaultNotes());
                    event.consume();
                });
                notes.visibleProperty().bind(BindingsHelper.map(getWrapper().getNotes(), s -> s == null));
                items.add(items.size(), notes);

                if (getWrapper().getEntry().getProvider() != null
                        && getWrapper().getEntry().getProvider().getCreationCategory() != null) {
                    var template = new MenuItem();
                    template.graphicProperty()
                            .bind(Bindings.createObjectBinding(
                                    () -> {
                                        var is = getWrapper().getTemplate().get();
                                        return is
                                                ? new FontIcon("mdi2c-credit-card-off-outline")
                                                : new FontIcon("mdi2c-credit-card-multiple-outline");
                                    },
                                    getWrapper().getTemplate()));
                    template.textProperty()
                            .bind(Bindings.createStringBinding(
                                    () -> {
                                        var is = getWrapper().getTemplate().get();
                                        return is
                                                ? AppI18n.get("untemplateConfiguration")
                                                : AppI18n.get("templateConfiguration");
                                    },
                                    AppI18n.activeLanguage(),
                                    getWrapper().getTemplate()));
                    template.setOnAction(event -> {
                        getWrapper().getEntry().setTemplate(!getWrapper().getTemplate().get());
                        event.consume();
                    });
                    items.add(template);
                }
            }

            if (cat == StoreActionCategory.DEVELOPER) {
                if (AppPrefs.get().developerMode().getValue()) {
                    var browse = new MenuItem(
                            AppI18n.get("browseInternalStorage"), new FontIcon("mdi2f-folder-open-outline"));
                    browse.setOnAction(event -> {
                        DesktopHelper.browseFile(getWrapper().getEntry().getDirectory());
                        event.consume();
                    });
                    items.add(browse);
                }

                if (AppPrefs.get().enableHttpApi().get()
                        || AppPrefs.get().enableMcpServer().get()) {
                    var copyId = new MenuItem(AppI18n.get("copyId"), new FontIcon("mdi2c-content-copy"));
                    copyId.setOnAction(event -> {
                        ClipboardHelper.copyText(getWrapper().getEntry().getUuid().toString());
                        event.consume();
                    });
                    items.add(copyId);
                }
            }

            if (cat == StoreActionCategory.APPEARANCE) {
                if (section.getDepth() == 1) {
                    var color = new Menu(AppI18n.get("color"), new FontIcon("mdi2f-format-color-fill"));
                    var none = new MenuItem();
                    none.textProperty().bind(AppI18n.observable("none"));
                    none.setOnAction(event -> {
                        getWrapper().getEntry().setColor(null);
                        event.consume();
                    });
                    none.setGraphic(DataStoreColor.createDisplayGraphic(null));
                    color.getItems().add(none);
                    Arrays.stream(DataStoreColor.values()).forEach(dataStoreColor -> {
                        MenuItem m = new MenuItem();
                        m.textProperty().bind(AppI18n.observable(dataStoreColor.getId()));
                        m.setOnAction(event -> {
                            getWrapper().getEntry().setColor(dataStoreColor);
                            event.consume();
                        });
                        m.setGraphic(DataStoreColor.createDisplayGraphic(dataStoreColor));
                        color.getItems().add(m);
                    });
                    items.add(color);
                }

                {
                    var tags = new Menu(AppI18n.get("tags"), new FontIcon("mdi2t-tag-text-outline"));

                    var allTags = StoreViewState.get().getAllAvailableTags();
                    for (String tag : allTags) {
                        var tagItem = new MenuItem(tag);
                        if (getWrapper().getTags().contains(tag)) {
                            tagItem.setGraphic(new FontIcon("mdi2c-check"));
                        }
                        tagItem.addEventFilter(ActionEvent.ACTION, event -> {
                            getWrapper().toggleTag(tag);
                            event.consume();
                        });
                        tags.getItems().add(tagItem);
                    }

                    if (allTags.size() > 0) {
                        tags.getItems().add(new SeparatorMenuItem());
                    }

                    var index = MenuHelper.createMenuItem(
                            new LabelGraphic.IconGraphic("mdi2t-tag-plus-outline"), "createTag");
                    index.setOnAction(event -> {
                        var tagName = new SimpleStringProperty();
                        var modal = ModalOverlay.of("addNewTag", new TextFieldComp(tagName).prefWidth(350));
                        modal.withDefaultButtons(() -> {
                            getWrapper().getEntry().addTag(tagName.getValue());
                        });
                        modal.show();
                        event.consume();
                    });
                    tags.getItems().add(index);

                    items.add(tags);
                }

                if (getWrapper().canToggleBreakOutCategory()) {
                    var breakOut = new MenuItem();
                    var is = getWrapper().getBreakoutCategory().isPresent();
                    if (is) {
                        breakOut.textProperty().bind(AppI18n.observable("mergeCategory"));
                        breakOut.setGraphic(new FontIcon("mdi2c-collapse-all-outline"));
                    } else {
                        breakOut.textProperty().bind(AppI18n.observable("breakOutCategory"));
                        breakOut.setGraphic(new FontIcon("mdi2e-expand-all-outline"));
                    }
                    breakOut.setOnAction(event -> {
                        if (is) {
                            getWrapper().mergeBreakOutCategory();
                        } else {
                            getWrapper().breakOutCategory();
                        }
                        event.consume();
                    });
                    items.add(breakOut);
                }
            }

            if (cat == StoreActionCategory.DELETION) {
                var del = new MenuItem(AppI18n.get("remove"), new FontIcon("mdal-delete_outline"));
                del.disableProperty()
                        .bind(Bindings.createBooleanBinding(
                                () -> {
                                    return !getWrapper().getDeletable().get();
                                },
                                getWrapper().getDeletable()));
                del.setOnAction(event -> {
                    getWrapper().delete(true);
                    event.consume();
                });
                del.setAccelerator(new KeyCodeCombination(KeyCode.DELETE));
                contextMenu.getItems().add(del);
            }

            if (items.isEmpty()) {
                continue;
            }

            contextMenu.getItems().addAll(items);
            contextMenu.getItems().add(new SeparatorMenuItem());
        }

        return contextMenu;
    }

    public static MenuItem buildMenuItemForAction(StoreEntryWrapper wrapper, ActionProvider p) {
        var leaf = p instanceof HubLeafProvider<?> l ? l : null;
        var branch = p instanceof HubBranchProvider<?> b ? b : null;
        var cs = leaf != null ? leaf : branch;

        if (cs == null || (leaf != null && leaf.isDefault())) {
            return null;
        }

        var name = cs.getName(wrapper.getEntry().ref());
        var icon = cs.getIcon(wrapper.getEntry().ref());
        var item = branch != null
                ? new Menu(null, icon.createGraphicNode())
                : new MenuItem(null, icon.createGraphicNode());
        item.textProperty().bind(name);

        Menu menu = item instanceof Menu m ? m : null;

        if (branch != null) {
            var items = branch.getChildren(wrapper.getEntry().ref()).stream()
                    .filter(actionProvider -> wrapper.showActionProvider(actionProvider, false))
                    .map(c -> buildMenuItemForAction(wrapper, c))
                    .toList();
            menu.getItems().addAll(items);
            return menu;
        }

        item.setOnAction(event -> {
            leaf.execute(wrapper.getEntry().ref());
            event.consume();
            if (event.getTarget() instanceof Menu m) {
                m.getParentPopup().hide();
            }
        });

        return item;
    }
}
