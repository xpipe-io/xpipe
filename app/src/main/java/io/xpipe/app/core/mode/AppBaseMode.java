package io.xpipe.app.core.mode;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.action.ActionProvider;
import io.xpipe.app.agent.AgentProxyManager;
import io.xpipe.app.agent.AgentSessionTracker;
import io.xpipe.app.agent.WarpAgent;
import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.beacon.BlobManager;
import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.browser.file.BrowserLocalFileSystem;
import io.xpipe.app.browser.icon.BrowserIconManager;
import io.xpipe.app.core.*;
import io.xpipe.app.core.check.*;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.core.window.AppWindowTitle;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.hub.creation.StoreQuickConnect;
import io.xpipe.app.hub.list.StoreFilterState;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.icon.SystemIconManager;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.PlatformInit;
import io.xpipe.app.platform.PlatformState;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.WorkspaceManager;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.rdp.RdpWindowsCredentials;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageInaccessibleDialog;
import io.xpipe.app.storage.DataStorageMigratedDialog;
import io.xpipe.app.storage.DataStorageSyncHandler;
import io.xpipe.app.store.StartOnInitStore;
import io.xpipe.app.terminal.TerminalDockHubManager;
import io.xpipe.app.terminal.TerminalLauncherManager;
import io.xpipe.app.terminal.TerminalView;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.update.UpdateAvailableDialog;
import io.xpipe.app.update.UpdateChangelogDialog;
import io.xpipe.app.update.UpdateNagDialog;
import io.xpipe.app.util.*;
import io.xpipe.app.webtop.WebtopAppListManager;
import io.xpipe.app.webtop.WebtopMode;

import java.util.concurrent.CountDownLatch;

public class AppBaseMode extends AppOperationMode {

    private boolean initialized;

    @Override
    public boolean isSupported() {
        return true;
    }

    @Override
    public String getId() {
        return "background";
    }

    @Override
    public void onSwitchTo() {
        if (initialized) {
            return;
        }

        // For debugging error handling
        // if (true) throw new IllegalStateException();

        TrackEvent.info("Initializing base mode components ...");
        AppCertStore.init();
        AppMainWindow.loadingText("initializingApp");
        AppWindowTitle.init();
        AppPathCorruptCheck.check();
        AppWindowsTempCheck.check();
        AppUserEnvironmentCheck.check();
        WindowsRegistry.init();
        // See whether AVs still flag the shell being opened
        // AppAvCheck.check();
        AppJavaOptionsCheck.check();
        AppHardwareAccelerationDisableCheck.check();
        AppSid.init();
        AppBeaconServer.init();
        AppLayoutModel.init();

        if (AppOperationMode.getStartupMode() == XPipeDaemonMode.GUI) {
            AppPtbDialog.showIfNeeded();
        }

        // If we downloaded an update, and decided to no longer automatically update, don't remind us!
        // You can still update manually in the about tab
        if (AppPrefs.get().updateChannel().getValue().isEnabled()) {
            if (AppDistributionType.get().getUpdateHandler().isUpdateSucceeded()) {
                UpdateAvailableDialog.showIfNeeded(true);
            }
        } else {
            UpdateNagDialog.showAndWaitIfNeeded();
        }

        var imagesLoaded = new CountDownLatch(1);
        var iconsInit = new CountDownLatch(1);
        var iconsLoaded = new CountDownLatch(1);
        var browserLoaded = new CountDownLatch(1);
        var shellLoaded = new CountDownLatch(1);
        var storageLoaded = new CountDownLatch(1);
        var localPrefsLoaded = new CountDownLatch(1);
        var syncPrefsLoaded = new CountDownLatch(1);
        var licenseLoaded = new CountDownLatch(1);
        ThreadHelper.load(
                true,
                () -> {
                    LicenseProvider.get().init();
                    licenseLoaded.countDown();
                    TrackEvent.info("License initialization thread completed");
                },
                () -> {
                    AppShellCheck.check();
                    LocalShell.init();
                    shellLoaded.countDown();
                    AppRosettaCheck.check();
                    AppWindowsArmCheck.check();
                    AppTestCommandCheck.check();
                    // This might be slow on macOS and might take longer than the platform init
                    AppPrefs.get().initDefaultValues();
                    WorkspaceManager.init();
                    AppWindowTitle.update();
                    localPrefsLoaded.countDown();
                    PlatformInit.init(true);
                    TrackEvent.info("Shell initialization thread completed");
                },
                () -> {
                    shellLoaded.await();
                    // The sync handler needs synced settings like the sync mode before it can pull,
                    // so use the values of the local vault copy until the pulled ones are loaded
                    AppPrefs.get().loadSynced();
                    DataStorageSyncHandler.getInstance().init();
                    if (DataStorageSyncHandler.getInstance().supportsSync()) {
                        AppMainWindow.loadingText("loadingGpg");
                        DataStorageSyncHandler.getInstance().prepareGpgIfNeeded();
                        AppMainWindow.loadingText("loadingGit");
                    }
                    DataStorageSyncHandler.getInstance().retrieveSyncedData();
                    AppMainWindow.loadingText("loadingSettings");
                    AppPrefs.initSynced();
                    syncPrefsLoaded.countDown();
                    // The vault login checks the license for team vaults
                    AppMainWindow.loadingText("checkingLicense");
                    licenseLoaded.await();
                    AppMainWindow.loadingText("loadingConnections");
                    DataStorage.init();
                    storageLoaded.countDown();
                    AppMcpServer.init();
                    iconsInit.await();
                    StoreFilterState.init();
                    StoreViewState.init();
                    StoreQuickConnect.init();
                    WebtopAppListManager.init();
                    AppMainWindow.loadingText("loadingSettings");
                    TrackEvent.info("Connection storage initialization thread completed");
                },
                () -> {
                    PlatformInit.init(true);
                    imagesLoaded.await();
                    browserLoaded.await();
                    iconsLoaded.await();
                    localPrefsLoaded.await();
                    AppMainWindow.loadingText("loadingUserInterface");
                    AppMainWindow.initContent();
                    TrackEvent.info("Window content initialization thread completed");
                },
                () -> {
                    AppFileWatcher.init();
                    FileBridge.init();
                    BlobManager.init();
                    TerminalView.init();
                    TerminalLauncherManager.init();
                    AgentSessionTracker.init();
                    AgentProxyManager.init();
                    TerminalDockHubManager.init();
                    RemoteDesktopWindow.init();
                    shellLoaded.await();
                    WarpAgent.init();
                    TrackEvent.info("File/Terminal initialization thread completed");
                },
                () -> {
                    PlatformInit.init(true);
                    AppImages.init();
                    imagesLoaded.countDown();
                    SystemIconManager.init();
                    syncPrefsLoaded.await();
                    SystemIconManager.initAdditional();
                    iconsInit.countDown();
                    storageLoaded.await();
                    SystemIconManager.prepareUsedIconImages();
                    iconsLoaded.countDown();
                    TrackEvent.info("Platform initialization thread completed");
                },
                () -> {
                    BrowserIconManager.init();
                    shellLoaded.await();
                    BrowserLocalFileSystem.init();
                    storageLoaded.await();
                    BrowserFullSessionModel.init();
                    browserLoaded.countDown();
                    TrackEvent.info("Browser initialization thread completed");
                });

        TrackEvent.info("Waiting for startup dialogs to close");
        AppDialog.waitForAllDialogsClose();
        DataStorageMigratedDialog.showIfNeeded();
        DataStorageInaccessibleDialog.showIfNeeded();
        UpdateChangelogDialog.showIfNeeded();

        WebtopMode.init();

        ActionProvider.initProviders();
        StartOnInitStore.init();

        AppConfigurationDialog.showIfNeeded();

        TrackEvent.info("Finished base components initialization");
        initialized = true;
    }

    @Override
    public void onSwitchFrom() {}

    @Override
    public void finalTeardown() throws Exception {
        TrackEvent.withInfo("Base mode shutdown started").build();
        AbstractAction.reset();
        AppMcpServer.reset();
        WarpAgent.reset();
        WorkspaceManager.reset();
        RemoteDesktopWindow.reset();
        RdpWindowsCredentials.reset();
        AppPrefs.reset();
        DataStorage.reset();
        DataStorageSyncHandler.getInstance().reset();
        SshLocalBridge.reset();
        BrowserFullSessionModel.resetDefault();
        LocalShell.reset(false);
        BrowserLocalFileSystem.reset();
        ProcModuleProvider.get().reset();
        AppBeaconServer.reset();

        if (AppMainWindow.get() != null) {
            AppMainWindow.get().hide();
            AppMainWindow.resetContent();
        }
        if (AppTray.get() != null) {
            PlatformThread.runLaterIfNeededBlocking(() -> AppTray.get().hide());
        }

        StoreViewState.reset();
        StoreFilterState.reset();
        AppLayoutModel.reset();
        AppThemeHandler.reset();
        AppMainWindow.reset();
        PlatformState.teardown();
        SystemIconManager.reset();
        BrowserIconManager.reset();
        AppImages.reset();
        AppResources.reset();
        AppExtensionManager.reset();
        AppDataLock.unlock();
        BlobManager.reset();
        FileBridge.reset();
        AppCertStore.reset();
        AppFileWatcher.reset();
        GlobalTimer.reset();
        LocalFileTracker.reset();
        DataStorage.release();
        TrackEvent.info("Base mode shutdown finished");
    }
}
