package io.xpipe.app.update;

import io.xpipe.app.comp.base.MarkdownComp;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.TrackEvent;

public class UpdateAvailableDialog {

    private static ModalOverlay current;

    public static boolean showIfNeeded(boolean wait) {
        return showIfNeeded(wait, true);
    }

    public static boolean showIfNeeded(boolean wait, boolean refresh) {
        if (AppProperties.get().getRunMode().isUnattended()) {
            return false;
        }

        UpdateHandler uh = AppDistributionType.get().getUpdateHandler();
        if (uh.getPreparedUpdate().getValue() == null) {
            return false;
        }

        // Check whether we still have the latest version prepared
        if (refresh) {
            uh.refreshUpdateCheckSilent(false, uh.getPreparedUpdate().getValue().getChannel());
            if (uh.getPreparedUpdate().getValue() == null) {
                return false;
            }
        }

        TrackEvent.withInfo("Showing update alert ...")
                .tag("version", uh.getPreparedUpdate().getValue().getVersion())
                .handle();
        var u = uh.getPreparedUpdate().getValue();

        var comp = new MarkdownComp(u.getBody() != null ? u.getBody() : "", s -> s, false);
        var modal = ModalOverlay.of("updateReadyAlertTitle", comp.prefWidth(600), null);
        for (var action : uh.createActions()) {
            modal.addButton(action);
        }

        // A newer update can be prepared while the dialog for a previous one is still open
        synchronized (UpdateAvailableDialog.class) {
            if (current != null) {
                current.close();
            }
            current = modal;
        }

        if (wait) {
            modal.showAndWait();
        } else {
            modal.show();
        }
        return true;
    }
}
