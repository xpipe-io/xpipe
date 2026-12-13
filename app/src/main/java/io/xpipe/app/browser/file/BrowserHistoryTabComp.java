package io.xpipe.app.browser.file;

import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppSizeBreakpoints;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableValue;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.layout.*;

import atlantafx.base.theme.Styles;

import java.util.LinkedHashMap;
import java.util.List;

public class BrowserHistoryTabComp extends SimpleRegionBuilder {

    private final BrowserFullSessionModel model;

    public BrowserHistoryTabComp(BrowserFullSessionModel model) {
        this.model = model;
    }

    @Override
    protected Region createSimple() {
        var state = BrowserHistorySavedStateImpl.get();
        var list = DerivedObservableList.wrap(state.getEntries(), true)
                .filtered(e -> {
                    if (DataStorage.get() == null) {
                        return false;
                    }

                    var entry = DataStorage.get().getStoreEntryIfPresent(e.getUuid());
                    if (entry.isEmpty()) {
                        return false;
                    }

                    if (!entry.get().getValidity().isUsable()) {
                        return false;
                    }

                    return true;
                })
                .getList();
        var empty = Bindings.createBooleanBinding(() -> list.isEmpty(), list);
        var contentDisplay = createListDisplay(list);
        var emptyDisplay = createEmptyDisplay();
        var map = new LinkedHashMap<BaseRegionBuilder<?, ?>, ObservableValue<Boolean>>();
        map.put(emptyDisplay, empty);
        map.put(contentDisplay, empty.not());
        var stack = new MultiContentComp(false, map);
        return stack.build();
    }

    private BaseRegionBuilder<?, ?> createListDisplay(ObservableList<BrowserHistorySavedState.Entry> list) {
        var state = BrowserHistorySavedStateImpl.get();

        var welcome = new BrowserGreetingComp();
        var header = new LabelComp(AppI18n.observable("browserWelcomeSystems")).apply(label -> label.setWrapText(true));
        var vbox = new VerticalComp(List.of(welcome, RegionBuilder.vspacer(4), header));
        vbox.apply(struc -> struc.setAlignment(Pos.CENTER_LEFT));

        var listBox = new ListBoxViewComp<>(
                        list,
                        list,
                        e -> {
                            var disable = new SimpleBooleanProperty();
                            var entryButton = entryButton(e, disable);
                            var dirButton = dirButton(e, disable);
                            return new HorizontalComp(List.of(entryButton, dirButton)).apply(struc -> {
                                ((Region) struc.getChildren().get(0))
                                        .prefHeightProperty()
                                        .bind(struc.heightProperty());
                                ((Region) struc.getChildren().get(1))
                                        .prefHeightProperty()
                                        .bind(struc.heightProperty());
                            });
                        },
                        true)
                .applyStructure(struc -> {
                    struc.getContent().setSpacing(10);
                });

        var tile = new TileButtonComp("restore", "restoreAllSessions", "mdmz-restore", actionEvent -> {
                    model.restoreState(state);
                    actionEvent.consume();
                })
                .maxWidth(2000)
                .describe(d -> d.nameKey("restoreAllSessions"));

        var layout =
                new VerticalComp(List.of(vbox, RegionBuilder.vspacer(5), listBox, RegionBuilder.hseparator(), tile));
        layout.style("welcome");
        layout.spacing(14);
        layout.maxWidth(1000);
        layout.apply(struc -> {
            struc.setMaxWidth(1000);
        });
        return layout;
    }

    private BaseRegionBuilder<?, ?> createEmptyDisplay() {
        var open = new IntroComp(
                "browserWelcomeEmpty",
                new LabelGraphic.CompGraphic(PrettyImageHelper.ofSpecificFixedSize("welcome/hips.svg", 100, 122)));
        open.setButtonGraphic(new LabelGraphic.IconGraphic("mdi2f-folder-open-outline"));
        open.setButtonAction(() -> {
            BrowserFullSessionModel.DEFAULT.openFileSystemAsync(
                    DataStorage.get().local().ref(), null, null, null);
        });

        var list = new IntroListComp(List.of(open));
        return list;
    }

    private BaseRegionBuilder<?, ?> entryButton(BrowserHistorySavedState.Entry e, BooleanProperty disable) {
        var entry = DataStorage.get().getStoreEntryIfPresent(e.getUuid());
        var graphic = entry.get().getEffectiveIconFile();
        var view = PrettyImageHelper.ofFixedSize(graphic, 22, 16);
        var name = Bindings.createStringBinding(
                () -> {
                    var n = DataStorage.get().getStoreEntryDisplayName(entry.get());
                    return AppPrefs.get().censorMode().get() ? "*".repeat(n.length()) : n;
                },
                AppPrefs.get().censorMode(),
                AppI18n.activeLanguage());
        return new ButtonComp(name, new LabelGraphic.NodeGraphic(() -> view.build()), () -> {
                    ThreadHelper.runAsync(() -> {
                        var storageEntry = DataStorage.get().getStoreEntryIfPresent(e.getUuid());
                        if (storageEntry.isPresent()) {
                            model.openFileSystemAsync(storageEntry.get().ref(), null, null, disable);
                        }
                    });
                })
                .apply(button -> button.minWidthProperty()
                        .bind(Bindings.createDoubleBinding(
                                () -> {
                                    return AppSizeBreakpoints.portraitMode().get() ? 170.0 : 300.0;
                                },
                                AppSizeBreakpoints.portraitMode())))
                .describe(
                        d -> d.name(new ReadOnlyStringWrapper(DataStorage.get().getStoreEntryDisplayName(entry.get()))))
                .disable(disable)
                .style("entry-button")
                .style(Styles.LEFT_PILL)
                .apply(struc -> struc.setAlignment(Pos.CENTER_LEFT));
    }

    private BaseRegionBuilder<?, ?> dirButton(BrowserHistorySavedState.Entry e, BooleanProperty disable) {
        var name = Bindings.createStringBinding(
                () -> {
                    var n = e.getPath();
                    return AppPrefs.get().censorMode().get()
                            ? "*".repeat(n.toString().length())
                            : n.toString();
                },
                AppPrefs.get().censorMode());
        return new ButtonComp(name, () -> {
                    ThreadHelper.runAsync(() -> {
                        model.restoreStateAsync(e, disable);
                    });
                })
                .describe(d -> d.name(new ReadOnlyStringWrapper(e.getPath().toString())))
                .disable(disable)
                .style("directory-button")
                .apply(struc -> struc.setMaxWidth(20000))
                .style(Styles.RIGHT_PILL)
                .hgrow()
                .apply(struc -> struc.setAlignment(Pos.CENTER_LEFT));
    }
}
