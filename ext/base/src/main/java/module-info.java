import io.xpipe.app.action.ActionProvider;
import io.xpipe.app.ext.DataStorageExtensionProvider;
import io.xpipe.app.store.DataStoreProvider;
import io.xpipe.ext.base.desktop.DesktopApplicationStoreProvider;
import io.xpipe.ext.base.host.AbstractHostCreationActionProvider;
import io.xpipe.ext.base.host.AbstractHostStoreProvider;
import io.xpipe.ext.base.host.CopyIpActionProvider;
import io.xpipe.ext.base.host.HostAddressSwitchBranchProvider;
import io.xpipe.ext.base.identity.*;
import io.xpipe.ext.base.script.*;
import io.xpipe.ext.base.service.*;
import io.xpipe.ext.base.store.*;

open module io.xpipe.ext.base {
    exports io.xpipe.ext.base.script;
    exports io.xpipe.ext.base.store;
    exports io.xpipe.ext.base.desktop;
    exports io.xpipe.ext.base.service;
    exports io.xpipe.ext.base.identity;
    exports io.xpipe.ext.base.host;

    requires java.desktop;
    requires tools.jackson.databind;
    requires com.fasterxml.jackson.annotation;
    requires java.net.http;
    requires static lombok;
    requires static javafx.controls;
    requires static io.xpipe.app;
    requires org.kordamp.ikonli.javafx;
    requires atlantafx.base;
    requires com.sun.jna.platform;
    requires com.sun.jna;
    requires javafx.base;
    requires javafx.graphics;
    requires org.bouncycastle.provider;

    provides ActionProvider with
            CopyIpActionProvider,
            IdentityApplyHubLeafProvider,
            AbstractHostCreationActionProvider,
            HostAddressSwitchBranchProvider,
            LocalIdentityConvertHubLeafProvider,
            MultiIdentityConvertHubLeafProvider,
            ModeIdentityConvertHubLeafProvider,
            MultiIdentitySwitchBranchProvider,
            RunBackgroundScriptActionProvider,
            RunHubBatchScriptActionProvider,
            RunHubScriptActionProvider,
            RunTerminalScriptActionProvider,
            ScriptCollectionSourceImportHubProvider,
            ScriptUrlSourceRefreshHubProvider,
            ScriptCollectionSourceRefreshHubProvider,
            ScriptCollectionSourceBrowseActionProvider,
            ScriptQuickEditHubLeafProvider,
            StoreStartActionProvider,
            StoreStopActionProvider,
            StoreForceStopActionProvider,
            StoreKillActionProvider,
            StorePauseActionProvider,
            StoreRestartActionProvider,
            SyncConfigHubLeafProvider,
            ServiceCopyAddressHubLeafProvider,
            RunScriptActionProviderMenu,
            ServiceRefreshHubProvider,
            RunFileScriptMenuProvider;
    provides DataStoreProvider with
            FixedServiceGroupStoreProvider,
            CustomServiceGroupStoreProvider,
            CustomServiceStoreProvider,
            MappedServiceStoreProvider,
            FixedServiceStoreProvider,
            ScriptStoreProvider,
            ScriptCollectionSourceStoreProvider,
            DesktopApplicationStoreProvider,
            LocalIdentityStoreProvider,
            SyncedIdentityStoreProvider,
            MultiIdentityStoreProvider,
            ModeIdentityStoreProvider,
            AbstractHostStoreProvider;
    provides DataStorageExtensionProvider with ScriptValidDataStorageProvider, PredefinedScriptDataStorageProvider;
}
