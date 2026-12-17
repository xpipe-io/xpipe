package io.xpipe.app.update;

import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppVersion;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.GlobalBooleanProperty;
import io.xpipe.app.platform.GlobalObjectProperty;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.UpdateChannel;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;

import lombok.Builder;
import lombok.Getter;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@SuppressWarnings("InfiniteLoopStatement")
@Getter
public abstract class UpdateHandler {

    // These are changed by background threads while the UI adds and removes listeners
    protected final Property<AvailableRelease> lastUpdateCheckResult = new GlobalObjectProperty<>();
    protected final Property<PreparedUpdate> preparedUpdate = new GlobalObjectProperty<>();
    protected final BooleanProperty busy = new GlobalBooleanProperty();
    protected final PerformedUpdate performedUpdate;
    protected final boolean updateSucceeded;

    protected UpdateHandler(boolean startBackgroundThread) {
        performedUpdate = AppCache.getNonNull("performedUpdate", PerformedUpdate.class, () -> null);
        var hasUpdated = performedUpdate != null;
        event("Was updated is " + hasUpdated);
        if (hasUpdated) {
            var current = AppVersion.parse(AppProperties.get().getVersion());
            var target = AppVersion.parse(performedUpdate.getNewVersion());
            // A newer version than the target means that it was updated by other means in the meantime
            updateSucceeded = AppProperties.get().getVersion().equals(performedUpdate.getNewVersion())
                    || (current.isPresent()
                            && target.isPresent()
                            && current.get().greaterThan(target.get()));
            AppCache.clear("performedUpdate");
            // On success, the prepared update no longer matches the current version
            // and is cleaned up together with its installer file below
            event("Found information about recent update");
        } else {
            updateSucceeded = true;
        }

        PreparedUpdate cachedPreparedUpdate = AppCache.getNonNull("preparedUpdate", PreparedUpdate.class, () -> null);
        preparedUpdate.setValue(cachedPreparedUpdate);

        // Check if the original version this was downloaded from is still the same
        if (preparedUpdate.getValue() != null
                && (!preparedUpdate
                                .getValue()
                                .getSourceVersion()
                                .equals(AppProperties.get().getVersion())
                        || !AppDistributionType.get()
                                .getId()
                                .equals(preparedUpdate.getValue().getSourceDist()))) {
            preparedUpdate.setValue(null);
        }

        // Check if somehow the downloaded version is equal to the current one
        if (preparedUpdate.getValue() != null
                && preparedUpdate
                        .getValue()
                        .getVersion()
                        .equals(AppProperties.get().getVersion())) {
            preparedUpdate.setValue(null);
        }

        // Check if file has been deleted
        if (preparedUpdate.getValue() != null
                && preparedUpdate.getValue().getFile() != null
                && !Files.exists(preparedUpdate.getValue().getFile())) {
            preparedUpdate.setValue(null);
        }

        // The cache listener is not attached yet, so rejected entries have to be cleaned up manually
        if (cachedPreparedUpdate != null && preparedUpdate.getValue() == null) {
            AppCache.clear("preparedUpdate");
            if (cachedPreparedUpdate.getFile() != null) {
                try {
                    Files.deleteIfExists(cachedPreparedUpdate.getFile());
                } catch (Exception e) {
                    ErrorEventFactory.fromThrowable(e).omit().handle();
                }
            }
        }

        preparedUpdate.addListener((c, o, n) -> {
            AppCache.update("preparedUpdate", n);
        });
        lastUpdateCheckResult.addListener((c, o, n) -> {
            if (n != null
                    && preparedUpdate.getValue() != null
                    && n.isUpdate()
                    && n.getVersion().equals(preparedUpdate.getValue().getVersion())) {
                return;
            }

            preparedUpdate.setValue(null);
        });

        if (startBackgroundThread && !AppProperties.get().getRunMode().isUnattended() && !AppProperties.get().isTest()) {
            startBackgroundUpdater();
        }
    }

    private void startBackgroundUpdater() {
        ThreadHelper.createPlatformThread("updater", true, () -> {
                    var checked = false;
                    ThreadHelper.sleep(Duration.ofMinutes(1).toMillis());
                    event("Starting background updater thread");
                    var run = !AppProperties.get().isRestarted();
                    while (true) {
                        var channel = AppPrefs.get() != null ? AppPrefs.get().updateChannel().getValue() : null;
                        if (run && channel != null && channel.isEnabled()) {
                            event("Performing background update");
                            refreshUpdateCheckSilent(!checked, channel);
                            checked = true;
                            prepareUpdate();
                        }

                        ThreadHelper.sleep(Duration.ofHours(1).toMillis());
                        run = true;
                    }
                })
                .start();
    }

    protected void event(String msg) {
        TrackEvent.builder().type("info").message(msg).handle();
    }

    protected final boolean isUpdate(String releaseVersion) {
        if (AppPrefs.get() != null
                && AppPrefs.get().developerMode().getValue()
                && AppPrefs.get().developerDisableUpdateVersionCheck().get()) {
            event("Bypassing version check");
            return true;
        }

        if (!AppProperties.get().getVersion().equals(releaseVersion)) {
            event("Release has a different version");
            return true;
        }

        return false;
    }

    public abstract boolean supportsDirectInstallation();

    public boolean supportsSpecificReleaseInstallation() {
        return true;
    }

    public final AvailableRelease refreshUpdateCheckSilent(boolean first, UpdateChannel channel) {
        try {
            return refreshUpdateCheck(first, channel);
        } catch (Exception ex) {
            ErrorEventFactory.fromThrowable(ex).discard().handle();
            return null;
        }
    }

    public final void prepareUpdate() {
        BooleanScope busyScope;
        synchronized (this) {
            if (busy.getValue()) {
                return;
            }

            if (lastUpdateCheckResult.getValue() == null) {
                return;
            }

            if (!lastUpdateCheckResult.getValue().isUpdate()) {
                return;
            }

            if (preparedUpdate.getValue() != null) {
                if (lastUpdateCheckResult
                        .getValue()
                        .getVersion()
                        .equals(preparedUpdate.getValue().getVersion())) {
                    event("Update is already prepared ...");
                    return;
                }
            }

            busyScope = new BooleanScope(busy).start();
        }

        try (var ignored = busyScope) {
            event("Performing update download ...");
            prepareUpdateImpl();

            // Show available update in PTB more aggressively
            if (AppProperties.get().isStaging()
                    && preparedUpdate.getValue() != null
                    && !AppOperationMode.isInStartup()) {
                UpdateAvailableDialog.showIfNeeded(false);
            }
        } catch (Throwable t) {
            ErrorEventFactory.fromThrowable(t).handle();
        }
    }

    public abstract List<ModalButton> createActions();

    public void prepareUpdateImpl() throws Exception {
        var changelogString =
                AppDownloads.downloadChangelog(lastUpdateCheckResult.getValue().getVersion());
        var rel = new PreparedUpdate(
                AppProperties.get().getVersion(),
                AppDistributionType.get().getId(),
                lastUpdateCheckResult.getValue().getVersion(),
                lastUpdateCheckResult.getValue().getReleaseUrl(),
                null,
                changelogString,
                lastUpdateCheckResult.getValue().getAssetType(),
                lastUpdateCheckResult.getValue().getChannel());
        preparedUpdate.setValue(rel);
    }

    public final void executeUpdateAndClose() {
        // Called from modal button actions on the platform thread, but the check below is a network request
        ThreadHelper.runFailableAsync(this::executeUpdateAndCloseImpl);
    }

    private void executeUpdateAndCloseImpl() {
        if (busy.getValue()) {
            return;
        }

        if (preparedUpdate.getValue() == null) {
            return;
        }

        var downloadFile = preparedUpdate.getValue().getFile();
        if (downloadFile != null && !Files.exists(downloadFile)) {
            return;
        }

        // Check if prepared update is still the latest.
        // We only do that here to minimize the sent requests by only executing when it's really necessary
        var available = AppDistributionType.get()
                .getUpdateHandler()
                .refreshUpdateCheckSilent(false, preparedUpdate.getValue().getChannel());
        if (preparedUpdate.getValue() == null) {
            return;
        }

        if (available != null
                && !available.getVersion().equals(preparedUpdate.getValue().getVersion())) {
            preparedUpdate.setValue(null);
            ThreadHelper.runAsync(() -> {
                prepareUpdate();
            });
            ErrorEventFactory.fromMessage("A newer update is available than the one which was prepared.")
                    .expected()
                    .handle();
            return;
        }

        event("Executing update ...");
        executeUpdate();
    }

    public void executeUpdate() {
        throw new UnsupportedOperationException();
    }

    public final AvailableRelease refreshUpdateCheck(boolean first, UpdateChannel channel) throws Exception {
        BooleanScope busyScope;
        synchronized (this) {
            if (busy.getValue()) {
                return lastUpdateCheckResult.getValue();
            }

            busyScope = new BooleanScope(busy).start();
        }

        try (var ignored = busyScope) {
            return refreshUpdateCheckImpl(first, channel);
        }
    }

    public abstract AvailableRelease refreshUpdateCheckImpl(boolean first, UpdateChannel channel) throws Exception;

    @Value
    @Builder
    @Jacksonized
    public static class PerformedUpdate {
        String name;
        String rawDescription;
        String newVersion;
    }

    @Value
    @Builder
    @Jacksonized
    public static class AvailableRelease {
        String sourceVersion;
        String sourceDist;
        String version;
        String releaseUrl;
        String downloadUrl;
        AppInstaller.InstallerAssetType assetType;
        Instant checkTime;
        boolean isUpdate;
        UpdateChannel channel;
    }

    @Value
    @Builder
    @Jacksonized
    public static class PreparedUpdate {
        String sourceVersion;
        String sourceDist;
        String version;
        String releaseUrl;
        Path file;
        String body;
        AppInstaller.InstallerAssetType assetType;
        UpdateChannel channel;

        // Prepared updates cached by older versions do not have a channel set
        public UpdateChannel getChannel() {
            return channel != null ? channel : UpdateChannel.forManualCheck();
        }
    }
}
