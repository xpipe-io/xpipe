package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.ext.AuthModuleProvider;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.util.ThreadHelper;

import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;

import lombok.SneakyThrows;

import java.util.List;

public class VaultAccessCategory extends AppPrefsCategory {

    @Override
    protected String getId() {
        return "vaultAccess";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2d-database-lock-outline");
    }

    @SneakyThrows
    public BaseRegionBuilder<?, ?> create() {
        var prefs = AppPrefs.get();
        var builder = new OptionsBuilder();

        var encryptVault = new SimpleBooleanProperty();
        // The pref is synced, so it can change when the vault is pulled
        Listeners.subscribeWeak(encryptVault, prefs.encryptAllVaultData(), (p, v) -> p.set(v));
        encryptVault.addListener((observable, oldValue, newValue) -> {
            // Also covers reverting the toggle after a cancel and updates from the pref itself
            if (newValue == prefs.encryptAllVaultData().get()) {
                return;
            }

            var busy = new SimpleBooleanProperty();
            if (!newValue) {
                var modal = ModalOverlay.of(
                        "confirmVaultUnencryptTitle", AppDialog.dialogTextKey("confirmVaultUnencryptContent"));
                modal.addButtonBarComp(new LabelComp(AppI18n.observable("applyingVaultChanges")).visible(busy));
                modal.addButtonBarComp(RegionBuilder.hspacer());
                modal.addButton(ModalButton.cancel(() -> {
                    Platform.runLater(() -> {
                        encryptVault.set(true);
                    });
                }));
                modal.addButton(new ModalButton("ok", () -> applyEncryptAll(modal, busy, false), false, true))
                        .loadingIndicator(busy);
                modal.show();
            } else {
                var content = new HorizontalComp(List.of(
                                new LoadingIconComp(busy, AppFontSizes::base),
                                new LabelComp(AppI18n.observable("applyingVaultChanges"))))
                        .spacing(10);
                var modal = ModalOverlay.of("encryptAllVaultData", content.prefWidth(600));
                modal.persist();
                modal.show();
                applyEncryptAll(modal, busy, true);
            }
        });

        builder.title("vaultAccess").sub(AuthModuleProvider.get().createVaultAccessOptions());
        builder.sub(new OptionsBuilder()
                        .pref(prefs.encryptAllVaultData)
                        .addToggle(encryptVault)
                        .pref(prefs.hideVaultEntryNames)
                        .addToggle(prefs.hideVaultEntryNames)
                        .hide(encryptVault.not()))
                .disable(prefs.enableGitStorage.not());
        return builder.buildComp();
    }

    private static void applyEncryptAll(ModalOverlay modal, BooleanProperty busy, boolean encrypt) {
        if (busy.get()) {
            return;
        }

        busy.set(true);
        AppPrefs.get().encryptAllVaultData.setValue(encrypt);
        ThreadHelper.runAsync(() -> {
            try {
                DataStorage.get().refreshStoreEntriesEncryption();
                DataStorage.get().save(false, true);
            } finally {
                Platform.runLater(() -> busy.set(false));
                modal.close();
            }
        });
    }
}
