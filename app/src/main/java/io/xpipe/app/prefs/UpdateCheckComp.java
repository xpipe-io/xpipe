package io.xpipe.app.prefs;

import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.TileButtonComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.update.UpdateAvailableDialog;
import io.xpipe.app.update.UpdateHandler;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.binding.Bindings;
import javafx.scene.layout.Region;

public class UpdateCheckComp extends SimpleRegionBuilder {

    private void showDialog() {
        ThreadHelper.runFailableAsync(() -> {
            AppDistributionType.get().getUpdateHandler().refreshUpdateCheckSilent(false, UpdateChannel.forManualCheck());
            // We just checked, so there's no need to check again
            UpdateAvailableDialog.showIfNeeded(false, false);
        });
    }

    private void refresh() {
        ThreadHelper.runFailableAsync(() -> {
            AppDistributionType.get().getUpdateHandler().refreshUpdateCheck(false, UpdateChannel.forManualCheck());
            AppDistributionType.get().getUpdateHandler().prepareUpdate();
        });
    }

    private static UpdateHandler.AvailableRelease getAvailableUpdate(UpdateHandler uh) {
        var result = uh.getLastUpdateCheckResult().getValue();
        return result != null && result.isUpdate() ? result : null;
    }

    @Override
    protected Region createSimple() {
        var uh = AppDistributionType.get().getUpdateHandler();
        var name = Bindings.createStringBinding(
                () -> {
                    if (uh.getBusy().getValue()) {
                        var available = getAvailableUpdate(uh);
                        if (available != null) {
                            return AppI18n.get("downloadingUpdate", available.getVersion());
                        }

                        return AppI18n.get("checkingForUpdates");
                    }

                    if (uh.getPreparedUpdate().getValue() != null) {
                        var prefix = !uh.supportsDirectInstallation()
                                ? AppI18n.get("updateReadyPortable")
                                : AppI18n.get("updateReady");
                        var version =
                                "Version " + uh.getPreparedUpdate().getValue().getVersion();
                        return prefix + " (" + version + ")";
                    }

                    var available = getAvailableUpdate(uh);
                    if (available != null) {
                        return AppI18n.get("updateAvailable", available.getVersion());
                    }

                    return AppI18n.get("checkForUpdates");
                },
                AppI18n.activeLanguage(),
                uh.getLastUpdateCheckResult(),
                uh.getPreparedUpdate(),
                uh.getBusy());
        var description = Bindings.createStringBinding(
                () -> {
                    if (uh.getBusy().getValue()) {
                        var available = getAvailableUpdate(uh);
                        if (available != null) {
                            return AppI18n.get("downloadingUpdateDescription");
                        }

                        return AppI18n.get("checkingForUpdatesDescription");
                    }

                    if (uh.getPreparedUpdate().getValue() != null) {
                        return AppDistributionType.get() == AppDistributionType.PORTABLE
                                ? AppI18n.get("updateReadyDescriptionPortable")
                                : AppI18n.get("updateReadyDescription");
                    }

                    var available = getAvailableUpdate(uh);
                    if (available != null) {
                        return AppI18n.get("updateAvailableDescription");
                    }

                    return AppI18n.get("checkForUpdatesDescription");
                },
                AppI18n.activeLanguage(),
                uh.getLastUpdateCheckResult(),
                uh.getPreparedUpdate(),
                uh.getBusy());
        var graphic = Bindings.createObjectBinding(
                () -> {
                    if (uh.getPreparedUpdate().getValue() != null) {
                        return "mdi2b-button-cursor";
                    }

                    if (uh.getBusy().getValue() && getAvailableUpdate(uh) != null) {
                        return "mdi2d-download";
                    }

                    return "mdi2r-refresh";
                },
                uh.getPreparedUpdate(),
                uh.getBusy(),
                uh.getLastUpdateCheckResult());
        return new TileButtonComp(name, description, graphic, actionEvent -> {
                    actionEvent.consume();
                    if (uh.getPreparedUpdate().getValue() != null) {
                        showDialog();
                        return;
                    }

                    refresh();
                })
                .style("update-button")
                .disable(uh.getBusy())
                .build();
    }
}
