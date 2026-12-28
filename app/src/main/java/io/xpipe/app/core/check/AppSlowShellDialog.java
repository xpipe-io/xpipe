package io.xpipe.app.core.check;

import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.process.ShellDialect;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.util.XPipeDaemonMode;

import java.time.Duration;

public class AppSlowShellDialog {

    public static void showIfNeeded(ShellDialect dialect, Duration duration) {
        if (OsType.ofLocal() != OsType.WINDOWS || duration.toSeconds() < 10) {
            return;
        }

        if (AppProperties.get().isTest()
                || AppOperationMode.isInShutdown()
                || AppOperationMode.getStartupMode() != XPipeDaemonMode.GUI) {
            return;
        }

        if (AppCache.getBoolean("slowShellDialogShown", false)) {
            return;
        }
        AppCache.update("slowShellDialogShown", true);

        var content = AppDialog.dialogText(AppI18n.observable(
                "slowShellContent", dialect.getDisplayName(), String.format("%.1f", duration.toMillis() / 1000.0)));
        var modal = ModalOverlay.of("slowShellTitle", content);
        modal.addButton(ModalButton.ok());
        // The caller holds the local shell lock, which the platform thread might wait for
        ThreadHelper.runFailableAsync(() -> AppDialog.show(modal));
    }
}
