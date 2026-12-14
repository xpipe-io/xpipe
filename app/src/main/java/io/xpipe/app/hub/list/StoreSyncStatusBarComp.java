package io.xpipe.app.hub.list;

import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.IconButtonComp;
import io.xpipe.app.core.window.AppWindowCorners;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.SidebarLocation;
import io.xpipe.app.prefs.SyncMode;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageSyncHandler;
import io.xpipe.app.storage.DataStorageSyncStatus;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.FailableRunnable;
import io.xpipe.app.util.ThreadHelper;

import javafx.animation.PauseTransition;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.util.Duration;

import atlantafx.base.theme.Styles;

public class StoreSyncStatusBarComp extends SimpleRegionBuilder {

    @Override
    protected Region createSimple() {
        var liveStatus = DataStorageSyncHandler.getInstance().getStatus();
        // The status can change rapidly during sync operations, so only show it once it has settled
        var status = new SimpleObjectProperty<>(liveStatus.getValue());
        var debounce = new PauseTransition(Duration.seconds(1));
        debounce.setOnFinished(event -> status.set(liveStatus.getValue()));

        var text = status.flatMap(DataStorageSyncStatus::getText);
        var button = new ButtonComp(
                text,
                status.map(DataStorageSyncStatus::getGraphic),
                () -> AppPrefs.get().selectCategory("vaultSync"));
        button.describe(d -> d.name(text).description(status.flatMap(DataStorageSyncStatus::getDescription)));
        button.style(Styles.FLAT);
        button.apply(struc -> {
            struc.setAlignment(Pos.CENTER);
            struc.setMaxWidth(Double.MAX_VALUE);
        });

        var buttonRegion = button.build();
        var bar = new HBox(buttonRegion);
        bar.setAlignment(Pos.CENTER);
        bar.getStyleClass().add("store-sync-status-bar");
        // The sync state lives for the whole session, so a permanent listener would keep every built bar alive
        Listeners.attachWithScene(bar, liveStatus, ignored -> debounce.playFromStart());
        AppWindowCorners.bind(
                bar,
                AppPrefs.get()
                        .sidebarLocation()
                        .map(l -> l == SidebarLocation.RIGHT ? AppWindowCorners.Corner.BOTTOM_LEFT : null),
                4);

        // The settings are fixed for the session, so the controls don't have to react to pref changes
        var settings = DataStorageSyncHandler.getInstance().getSettings();
        var manual = settings.isEnabled()
                && settings.getRemote() != null
                && !settings.getRemote().isBlank()
                && settings.getSyncMode() == SyncMode.MANUAL;
        if (manual) {
            var busy = new SimpleBooleanProperty();
            bar.getChildren()
                    .addAll(
                            createManualButton("mdi2d-download", "pullChanges", busy, () -> DataStorage.get()
                                    .pullManually()),
                            createManualButton("mdi2u-upload", "pushChanges", busy, () -> DataStorage.get()
                                    .pushManually()));
        }
        return bar;
    }

    private Region createManualButton(
            String icon, String nameKey, BooleanProperty busy, FailableRunnable<Exception> action) {
        // Don't disable the button while busy, a disabled focus owner moves the focus into the connection list,
        // which then scrolls to the newly focused entry
        var button = new IconButtonComp(icon, () -> {
            if (busy.get()) {
                return;
            }

            ThreadHelper.runFailableAsync(() -> {
                BooleanScope.executeExclusive(busy, action);
            });
        });
        button.describe(d -> d.nameKey(nameKey));
        button.apply(struc -> {
            struc.minWidthProperty().bind(struc.heightProperty());
            struc.prefWidthProperty().bind(struc.heightProperty());
            struc.maxWidthProperty().bind(struc.heightProperty());
        });
        return button.build();
    }
}
