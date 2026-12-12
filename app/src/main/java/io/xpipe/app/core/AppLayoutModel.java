package io.xpipe.app.core;

import io.xpipe.app.browser.BrowserFullSessionComp;
import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.hub.list.StoreLayoutComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.UserReportComp;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.AppPrefsComp;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.terminal.TerminalDockHubManager;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.*;
import io.xpipe.app.webtop.WebtopAppListDialog;
import io.xpipe.app.webtop.WebtopAppListManager;
import io.xpipe.app.webtop.WebtopModeComp;

import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.Value;
import lombok.experimental.NonFinal;
import lombok.extern.jackson.Jacksonized;
import org.int4.fx.builders.FX;
import org.kordamp.ikonli.javafx.FontIcon;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class AppLayoutModel {

    private static AppLayoutModel INSTANCE;

    @Getter
    private final SavedState savedState;

    @Getter
    private final List<Entry> entries;

    @Getter
    private final Property<Entry> selected;

    private final ObservableList<QueueEntry> queueEntries;

    @Getter
    private final BooleanProperty ptbAvailable = new SimpleBooleanProperty();

    @Getter
    private final BooleanProperty portraitLayoutCollapsed = new SimpleBooleanProperty();

    public AppLayoutModel(SavedState savedState) {
        this.savedState = savedState;
        this.entries = createEntryList();
        this.selected = new SimpleObjectProperty<>(entries.getFirst());
        this.queueEntries = FXCollections.observableArrayList();
    }

    public static AppLayoutModel get() {
        return INSTANCE;
    }

    public static void init() {
        var state = AppCache.getNonNull("layoutState", SavedState.class, () -> new SavedState(270, 300));
        INSTANCE = new AppLayoutModel(state);
        INSTANCE.addListeners();
    }

    private void addListeners() {
        getSelected().addListener((c, o, n) -> {
            if (o != null && o.equals(getEntries().get(2))) {
                var prefs = AppPrefs.get();
                if (prefs != null) {
                    prefs.save();
                }
                var storage = DataStorage.get();
                if (storage != null) {
                    ThreadHelper.runAsync(() -> {
                        storage.refreshStoreEntries();
                        storage.saveAsync();
                    });
                }

                if (prefs != null && prefs.getRequiresRestart().get()) {
                    GlobalTimer.delay(
                            () -> {
                                showPrefsRestartDialog();
                            },
                            Duration.ofSeconds(1));
                    AppPrefs.get().getRequiresRestart().set(false);
                }

                if (prefs != null && WebtopAppListManager.get() != null) {
                    WebtopAppListManager.get().showDialogIfNeeded();
                }
            }

            if (o != null && o.equals(getEntries().get(0))) {
                var svs = StoreViewState.get();
                if (svs != null) {
                    svs.triggerStoreListUpdate();
                }
            }
        });

        AppPrefs.get().getRequiresRestart().addListener((observable, oldValue, newValue) -> {
            if (newValue && !entries.get(2).equals(selected.getValue())) {
                showPrefsRestartDialog();
            }
        });

        var portraitExpanded = new SimpleBooleanProperty(true);
        var toggleExpand = new AppLayoutModel.QueueEntry(
                AppI18n.observable("expand"),
                new ReadOnlyObjectWrapper<>(new LabelGraphic.NodeGraphic(() -> {
                    var inner = new FontIcon("mdi2a-arrow-expand-horizontal");
                    inner.getStyleClass().add("graphic");
                    inner.getStyleClass().add("accent-icon");
                    return inner;
                })),
                () -> {
                    portraitExpanded.set(!portraitExpanded.get());
                    return false;
                },
                true);
        AppSizeBreakpoints.compactMode().subscribe(v -> {
            if (v) {
                showQueueEntry(toggleExpand);
                portraitExpanded.set(false);
            } else {
                hideQueueEntry(toggleExpand);
                portraitExpanded.set(true);
            }
        });
        portraitLayoutCollapsed.bind(Bindings.createBooleanBinding(
                () -> {
                    return AppSizeBreakpoints.compactMode().get() && !portraitExpanded.get();
                },
                portraitExpanded,
                AppSizeBreakpoints.compactMode()));
    }

    private void showPrefsRestartDialog() {
        if (!AppOperationMode.isInShutdown()) {
            var modal = ModalOverlay.of("prefsRestartTitle", AppDialog.dialogTextKey("prefsRestartContent"));
            modal.addButton(ModalButton.cancel());
            modal.addButton(new ModalButton("restart", () -> AppRestart.restart(), true, true));
            modal.show();
        }
    }

    public static void reset() {
        if (INSTANCE == null) {
            return;
        }

        AppCache.update("layoutState", INSTANCE.savedState);
        INSTANCE = null;
    }

    public synchronized void hideQueueEntry(QueueEntry entry) {
        queueEntries.remove(entry);
    }

    public ObservableList<QueueEntry> getQueueEntriesRaw() {
        return queueEntries;
    }

    public synchronized List<QueueEntry> getQueueEntries() {
        var copy = new ArrayList<>(queueEntries);
        return copy;
    }
    
    public void showQueueEntry(QueueEntry entry) {
        showQueueEntry(entry, null, true);
    }

    public synchronized void showQueueEntry(QueueEntry entry, Duration duration, boolean allowDuplicates) {
        if (!allowDuplicates && queueEntries.contains(entry)) {
            return;
        }

        queueEntries.add(entry);
        if (duration != null) {
            GlobalTimer.delay(
                    () -> {
                        synchronized (this) {
                            queueEntries.remove(entry);
                        }
                    },
                    duration);
        }
    }

    public boolean isSettingsActive() {
        return entries.indexOf(selected.getValue()) == 2;
    }

    public void selectBrowser() {
        PlatformThread.runLaterIfNeeded(() -> {
            selected.setValue(entries.get(1));
        });
    }

    public void selectSettings() {
        PlatformThread.runLaterIfNeeded(() -> {
            selected.setValue(entries.get(2));
        });
    }

    public void selectLicense() {
        PlatformThread.runLaterIfNeeded(() -> {
            selected.setValue(entries.get(3));
        });
    }

    public void selectConnections() {
        PlatformThread.runLaterIfNeeded(() -> {
            selected.setValue(entries.getFirst());
        });
    }

    private List<Entry> createEntryList() {
        var l = new ArrayList<>(List.of(
                new Entry(
                        AppI18n.observable("connections"),
                        new LabelGraphic.IconGraphic("mdi2c-connection"),
                        new StoreLayoutComp(),
                        () -> {
                            ThreadHelper.runAsync(() -> {
                                TerminalDockHubManager.get().hideDock();
                            });
                        },
                        new KeyCodeCombination(KeyCode.DIGIT1, KeyCombination.SHORTCUT_DOWN)),
                createBrowserEntry(),
                new Entry(
                        AppI18n.observable("settings"),
                        new LabelGraphic.IconGraphic("mdsmz-miscellaneous_services"),
                        new AppPrefsComp(),
                        null,
                        new KeyCodeCombination(KeyCode.DIGIT3, KeyCombination.SHORTCUT_DOWN)),
                new Entry(
                        AppI18n.observable("explorePlans"),
                        new LabelGraphic.IconGraphic("mdi2p-professional-hexagon"),
                        LicenseProvider.get().overviewPage(),
                        null,
                        null)));

        if (AppDistributionType.get() != AppDistributionType.WEBTOP) {
            l.add(new Entry(
                    AppI18n.observable("webtop"),
                    new LabelGraphic.IconGraphic("mdal-desktop_mac"),
                    null,
                    () -> ProcModuleProvider.get().showWebtopDeploymentDialog(),
                    null));
        } else {
            l.add(new Entry(
                    AppI18n.observable("webtopMode"),
                    new LabelGraphic.IconGraphic("mdi2t-tablet-cellphone"),
                    null,
                    () -> WebtopModeComp.showDialog(),
                    null));
            l.add(new Entry(
                    AppI18n.observable("webtopAppList"),
                    new LabelGraphic.IconGraphic("mdi2a-archive-sync-outline"),
                    null,
                    () -> WebtopAppListDialog.show(List.of()),
                    null));
            l.add(new Entry(
                    AppI18n.observable("webtopMobileConnect"),
                    new LabelGraphic.IconGraphic("mdi2c-cast-connected"),
                    null,
                    () -> {
                        selectConnections();
                        ProcModuleProvider.get().showLocalWebtopMobileConnectDialog();
                    },
                    null));
        }

        l.add(new Entry(
                AppI18n.observable("docs"),
                new LabelGraphic.IconGraphic("mdi2b-book-open-variant"),
                null,
                () -> Hyperlinks.open(DocumentationLink.getRoot()),
                null));

        if (AppDistributionType.get() != AppDistributionType.WEBTOP) {
            l.add(new Entry(
                    AppI18n.observable("visitGithubRepository"),
                    new LabelGraphic.IconGraphic("mdi2g-github"),
                    null,
                    () -> Hyperlinks.open(Hyperlinks.GITHUB),
                    null));
            l.add(new Entry(
                    AppI18n.observable("discord"),
                    new LabelGraphic.IconGraphic("bi-discord"),
                    null,
                    () -> Hyperlinks.open(Hyperlinks.DISCORD),
                    null));
        }

        l.add(new Entry(
                AppI18n.observable("feedback"),
                new LabelGraphic.IconGraphic("mdoal-bug_report"),
                null,
                () -> {
                    var event = ErrorEventFactory.fromMessage("User Report");
                    if (AppLogs.get().isWriteToFile()) {
                        event.attachment(AppLogs.get().getSessionLogsDirectory());
                    }
                    UserReportComp.show(event.build(), true);
                },
                null));

        return l;
    }

    @Data
    @Builder
    @Jacksonized
    public static class SavedState {

        double sidebarWidth;
        double browserConnectionsWidth;
    }

    // busy: shows a loading spinner on the sidebar button while true, can be null
    public record Entry(
            ObservableValue<String> name,
            LabelGraphic icon,
            BaseRegionBuilder<?, ?> comp,
            Runnable action,
            KeyCombination combination,
            ObservableValue<Boolean> busy) {

        public Entry(
                ObservableValue<String> name,
                LabelGraphic icon,
                BaseRegionBuilder<?, ?> comp,
                Runnable action,
                KeyCombination combination) {
            this(name, icon, comp, action, combination, null);
        }
    }

    private static Entry createBrowserEntry() {
        var running = PlatformThread.sync(BrowserFullSessionModel.DEFAULT.getTransferRunning());
        var base = AppI18n.observable("browser");
        var name = Bindings.createStringBinding(
                () -> running.getValue()
                        ? base.getValue() + " (" + AppI18n.get("transferInProgress") + ")"
                        : base.getValue(),
                running,
                base);
        return new Entry(
                name,
                new LabelGraphic.IconGraphic("mdi2f-file-cabinet"),
                new BrowserFullSessionComp(BrowserFullSessionModel.DEFAULT),
                null,
                new KeyCodeCombination(KeyCode.DIGIT2, KeyCombination.SHORTCUT_DOWN),
                running);
    }

    @Value
    @NonFinal
    @AllArgsConstructor
    public static class QueueEntry {

        public static QueueEntry ofNotification(String nameKey, String icon) {
            return new QueueEntry(AppI18n.observable(nameKey), new LabelGraphic.IconGraphic(icon), () -> true);
        }

        public static QueueEntry ofNotification(String nameKey, String modalKey, String icon, boolean hideOnClick) {
            return new QueueEntry(AppI18n.observable(nameKey), new LabelGraphic.IconGraphic(icon), () -> {
                AppDialog.information(modalKey);
                return hideOnClick;
            });
        }

        public QueueEntry(ObservableValue<String> name, LabelGraphic icon, Supplier<Boolean> action) {
            this.name = name;
            this.icon = new ReadOnlyObjectWrapper<>(icon);
            this.action = action;
            this.top = false;
        }

        public QueueEntry(ObservableValue<String> name, ObservableValue<LabelGraphic> icon, Supplier<Boolean> action) {
            this.name = name;
            this.icon = icon;
            this.action = action;
            this.top = false;
        }

        ObservableValue<String> name;
        ObservableValue<LabelGraphic> icon;
        Supplier<Boolean> action;
        boolean top;

        public void execute() {
            ThreadHelper.runAsync(() -> {
                executeSync();
            });
        }

        public void executeSync() {
            try {
                var r = getAction().get();
                if (r) {
                    PlatformThread.runLaterIfNeeded(() -> {
                        AppLayoutModel.get().hideQueueEntry(this);
                    });
                }
            } catch (Throwable t) {
                PlatformThread.runLaterIfNeeded(() -> {
                    AppLayoutModel.get().hideQueueEntry(this);
                });
                throw t;
            }
        }

        public void hide() {
            AppLayoutModel.get().hideQueueEntry(this);
        }
    }
}
