package io.xpipe.app.storage;

import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.prefs.AppPrefs;

public class DataStorageInaccessibleDialog {

    public static void showIfNeeded() {
        if (!(DataStorage.get() instanceof StandardStorage storage)) {
            return;
        }

        var count = storage.getInitialInaccessibleEntryCount();
        if (count == 0) {
            return;
        }

        var modal = ModalOverlay.of(
                "vaultInaccessibleTitle",
                AppDialog.dialogText(AppI18n.observable("vaultInaccessibleContent", count)));
        modal.addButton(
                new ModalButton("openSettings", () -> AppPrefs.get().selectCategory("vaultAccess"), true, true));
        modal.show();
    }
}
