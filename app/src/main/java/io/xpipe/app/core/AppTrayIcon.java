package io.xpipe.app.core;

import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageSyncHandler;
import io.xpipe.app.util.LocalExec;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import java.awt.*;
import java.io.IOException;
import java.net.URL;
import javax.imageio.ImageIO;

public class AppTrayIcon {

    private final SystemTray tray;
    private final TrayIcon trayIcon;

    public AppTrayIcon() {
        ensureSystemTraySupported();

        tray = SystemTray.getSystemTray();

        var image =
                switch (OsType.ofLocal()) {
                    case OsType.Windows ignored -> "logo/full/logo_16x16.png";
                    case OsType.Linux ignored -> "logo/full/logo_24x24.png";
                    case OsType.MacOs ignored -> "logo/padded/logo_24x24.png";
                };
        var url = AppResources.getIntegratedResourceURL(AppResources.MAIN_MODULE, image).orElseThrow();

        PopupMenu popupMenu = new PopupMenu();
        this.trayIcon =
                new TrayIcon(loadImageFromURL(url), App.getApp().getStage().getTitle(), popupMenu);
        this.trayIcon.setToolTip(AppNames.ofCurrent().getName());
        this.trayIcon.setImageAutoSize(true);

        {
            var open = new MenuItem(AppI18n.get("open"));
            open.addActionListener(e -> {
                tray.remove(trayIcon);
                AppOperationMode.switchToAsync(AppOperationMode.GUI);
            });
            popupMenu.add(open);
        }

        {
            var quit = new MenuItem(AppI18n.get("quit"));
            quit.addActionListener(e -> {
                var closingMenu = new PopupMenu();
                var mi = new MenuItem(AppI18n.get(
                                DataStorage.get() != null
                                                && DataStorageSyncHandler.getInstance()
                                                        .supportsSync()
                                        ? "synchronizingChanges"
                                        : "savingChanges")
                        + " ...");
                closingMenu.add(mi);
                trayIcon.setPopupMenu(closingMenu);

                ThreadHelper.runAsync(() -> {
                    AppOperationMode.shutdown(false);
                });
            });
            popupMenu.add(quit);
        }

        trayIcon.addActionListener(e -> {
            if (AppOperationMode.isInShutdown()) {
                return;
            }

            if (OsType.ofLocal() != OsType.MACOS) {
                tray.remove(trayIcon);
                AppOperationMode.switchToAsync(AppOperationMode.GUI);
            }
        });
    }

    private static Image loadImageFromURL(URL iconImagePath) {
        try {
            return ImageIO.read(iconImagePath);
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return AppImages.toAwtImage(AppImages.DEFAULT_IMAGE);
        }
    }

    private void ensureSystemTraySupported() {
        if (!SystemTray.isSupported()) {
            throw new UnsupportedOperationException(
                    "SystemTray icons are not " + "supported by the current desktop environment.");
        }
    }

    public void show() {
        EventQueue.invokeLater(() -> {
            try {
                tray.add(this.trayIcon);
            } catch (Exception e) {
                // This can sometimes fail on Linux
                ErrorEventFactory.fromThrowable("Unable to add TrayIcon", e)
                        .expected()
                        .handle();
            }
        });
    }

    public void hide() {
        EventQueue.invokeLater(() -> {
            tray.remove(trayIcon);
        });
    }

    public void showErrorMessage(String title, String message) {
        if (OsType.ofLocal() == OsType.MACOS) {
            showMacAlert(title, message, AppI18n.get("errorOccurred"));
        } else {
            EventQueue.invokeLater(() -> {
                this.trayIcon.displayMessage(title, message, TrayIcon.MessageType.ERROR);
            });
        }
    }

    private static String escapeAppleScriptString(String s) {
        if (s == null) {
            return "";
        }

        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void showMacAlert(String subTitle, String message, String title) {
        String execute = String.format(
                "display notification \"%s\"" + " with title \"%s\"" + " subtitle \"%s\"",
                escapeAppleScriptString(message), escapeAppleScriptString(title), escapeAppleScriptString(subTitle));
        LocalExec.executeAsync("osascript", "-e", execute);
    }
}
