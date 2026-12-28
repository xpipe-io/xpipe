package io.xpipe.app.prefs;

import io.xpipe.app.agent.ExternalAgent;
import io.xpipe.app.core.*;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.editor.ExternalEditorType;
import io.xpipe.app.ext.PrefsProvider;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.icon.SystemIconSource;
import io.xpipe.app.identity.IdentityMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.*;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellDialect;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.pwman.PasswordManager;
import io.xpipe.app.rdp.ExternalRdpClient;
import io.xpipe.app.secret.InPlaceSecretValue;
import io.xpipe.app.spice.ExternalSpiceClient;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.terminal.ExternalTerminalType;
import io.xpipe.app.terminal.TerminalExitAction;
import io.xpipe.app.terminal.TerminalMultiplexer;
import io.xpipe.app.terminal.TerminalPrompt;
import io.xpipe.app.terminal.TerminalSplitStrategy;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.*;
import io.xpipe.app.vnc.ExternalVncClient;
import io.xpipe.app.vnc.InternalVncClient;
import io.xpipe.app.vnc.VncCategory;

import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableDoubleValue;
import javafx.beans.value.ObservableStringValue;
import javafx.beans.value.ObservableValue;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Value;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.type.TypeFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.*;

public final class AppPrefs {

    private static AppPrefs INSTANCE;

    private boolean localInitialized;
    private boolean syncInitialized;
    private boolean syncedValuesLoaded;
    private final List<Mapping> mapping = new ArrayList<>();
    private FileTime syncedFileModifiedTime;
    private FileTime notesFileModifiedTime;

    public static void initLocal() {
        INSTANCE = new AppPrefs();
        PrefsProvider.getAll().forEach(prov -> prov.addPrefs(INSTANCE.extensionHandler));
        INSTANCE.loadLocal();
        INSTANCE.localInitialized = true;
        INSTANCE.fixLocalValues();
    }

    public static void initSynced() {
        INSTANCE.loadSynced();
        INSTANCE.syncInitialized = true;
    }

    public static void reset() {
        INSTANCE.save();

        // Keep instance as we might need some values on shutdown, e.g. on update with terminals
        // INSTANCE = null;
    }

    public static AppPrefs get() {
        return INSTANCE;
    }

    @Getter
    private final BooleanProperty requiresRestart = new GlobalBooleanProperty(false);

    // Incremented when the settings menu is left, for state that should only be refreshed once after all changes
    private final IntegerProperty exitCounter = new SimpleIntegerProperty(0);

    public ObservableValue<Number> exitCounter() {
        return exitCounter;
    }

    public void notifyExit() {
        exitCounter.set(exitCounter.get() + 1);
    }

    final BooleanProperty disableHardwareAcceleration = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("disableHardwareAcceleration")
            .valueClass(Boolean.class)
            .requiresRestart(true)
            .build());
    final BooleanProperty preferMonochromeIcons = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("preferMonochromeIcons")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty useExternalNetcatForProxies = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("useExternalNetcatForProxies")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty pinLocalMachineOnStartup = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("pinLocalMachineOnStartup")
            .valueClass(Boolean.class)
            .requiresRestart(true)
            .build());
    final BooleanProperty hideVaultEntryNames = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .sync(true)
            .key("hideVaultEntryNames")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty enableHttpApi = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("enableHttpApi")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .documentationLink(DocumentationLink.API)
            .build());
    final BooleanProperty enableMcpServer = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("enableMcpServer")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .documentationLink(DocumentationLink.MCP)
            .build());
    final StringProperty mcpAdditionalContext = map(Mapping.builder()
            .property(new GlobalStringProperty(null))
            .key("mcpAdditionalContext")
            .valueClass(String.class)
            .requiresRestart(true)
            .log(false)
            .documentationLink(DocumentationLink.MCP_CONTEXT)
            .build());
    final BooleanProperty dontAutomaticallyStartVmSshServer = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .sync(true)
            .key("dontAutomaticallyStartVmSshServer")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty dontAcceptNewHostKeys = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .sync(true)
            .key("dontAcceptNewHostKeys")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    public final BooleanProperty performanceMode = map(Mapping.builder()
            .property(new GlobalBooleanProperty())
            .key("performanceMode")
            .valueClass(Boolean.class)
            .build());
    final BooleanProperty reduceColorAccents = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("reduceColorAccents")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty limitedTouchscreenMode = map(Mapping.builder()
            .property(new GlobalBooleanProperty())
            .key("limitedTouchscreenMode")
            .valueClass(Boolean.class)
            .requiresRestart(true)
            .build());
    final ObjectProperty<SidebarLocation> sidebarLocation = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(SidebarLocation.LEFT))
            .key("sidebarLocation")
            .valueClass(SidebarLocation.class)
            .build());
    public final ObjectProperty<AppTheme> theme = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("theme")
            .valueClass(AppTheme.class)
            .build());
    final BooleanProperty useSystemFont = map(Mapping.builder()
            .property(new GlobalBooleanProperty(OsType.ofLocal() != OsType.MACOS))
            .key("useSystemFont")
            .valueClass(Boolean.class)
            .build());
    public final Property<Integer> uiScale = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("uiScale")
            .valueClass(Integer.class)
            .requiresRestart(true)
            .build());
    final BooleanProperty saveWindowLocation = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("saveWindowLocation")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final Property<Integer> backgroundSessionInactivityTimeout = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("backgroundSessionInactivityTimeout")
            .valueClass(Integer.class)
            .requiresRestart(false)
            .sync(true)
            .build());
    final BooleanProperty preferTerminalTabs = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("preferTerminalTabs")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final ObjectProperty<ExternalTerminalType> terminalType = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("terminalType")
            .valueClass(ExternalTerminalType.class)
            .requiresRestart(false)
            .documentationLink(DocumentationLink.TERMINAL)
            .build());
    final ObjectProperty<ExternalRdpClient> rdpClientType = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("rdpClientType")
            .valueClass(ExternalRdpClient.class)
            .requiresRestart(false)
            .documentationLink(DocumentationLink.RDP)
            .build());
    final StringProperty notesTemplate = new GlobalStringProperty(null);
    final DoubleProperty windowOpacity = map(Mapping.builder()
            .property(new GlobalDoubleProperty(1.0))
            .key("windowOpacity")
            .valueClass(Double.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty clearTerminalOnInit = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("clearTerminalOnInit")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final Property<List<SystemIconSource>> iconSources = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(new ArrayList<>()))
            .key("iconSources")
            .valueType(
                    TypeFactory.createDefaultInstance().constructType(new TypeReference<List<SystemIconSource>>() {}))
            .sync(true)
            .build());
    // Synced with the vault, as the mode identities that refer to them are as well
    final Property<List<IdentityMode>> identityModes = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(new ArrayList<>()))
            .key("identityModes")
            .valueType(TypeFactory.createDefaultInstance().constructType(new TypeReference<List<IdentityMode>>() {}))
            .sync(true)
            .build());
    public final BooleanProperty useLocalFallbackShell = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("useLocalFallbackShell")
            .valueClass(Boolean.class)
            .requiresRestart(true)
            .build());
    final Property<ShellDialect> localShellDialect = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(
                    ProcModuleProvider.get().getAvailableLocalDialects().getFirst()))
            .key("localShellDialect")
            .valueClass(ShellDialect.class)
            .sync(false)
            .requiresRestart(true)
            .build());

    public final Property<Boolean> alwaysConfirmElevation = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(false))
            .sync(true)
            .key("alwaysConfirmElevation")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    public final BooleanProperty focusWindowOnNotifications = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("focusWindowOnNotifications")
            .valueClass(Boolean.class)
            .build());
    public final BooleanProperty dontCachePasswords = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .sync(true)
            .key("dontCachePasswords")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    public final Property<ExternalVncClient> vncClient = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(InternalVncClient.builder().build()))
            .key("vncClient")
            .valueClass(ExternalVncClient.class)
            .documentationLink(DocumentationLink.VNC)
            .build());
    public final Property<ExternalSpiceClient> spiceClient = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("spiceClient")
            .valueClass(ExternalSpiceClient.class)
            .build());
    final Property<ExternalAgent> agent = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("agent")
            .valueClass(ExternalAgent.class)
            .requiresRestart(false)
            .build());
    final Property<UUID> agentProxy = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("agentProxy")
            .valueClass(UUID.class)
            .requiresRestart(false)
            .build());
    final Property<PasswordManager<?>> passwordManager = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("passwordManager")
            .valueClass(PasswordManager.class)
            .log(false)
            .documentationLink(DocumentationLink.PASSWORD_MANAGER)
            .build());
    final Property<ShellScript> terminalInitScript = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(null))
            .key("terminalInitScript")
            .valueClass(ShellScript.class)
            .log(false)
            .build());
    final ObjectProperty<HttpProxy> httpProxy = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("httpProxy")
            .valueClass(HttpProxy.class)
            .requiresRestart(true)
            .log(false)
            .documentationLink(DocumentationLink.PROXY)
            .build());
    final ObjectProperty<String> noProxyList = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("noProxy")
            .valueClass(String.class)
            .requiresRestart(true)
            .build());
    final Property<UUID> terminalProxy = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("terminalProxy")
            .valueClass(UUID.class)
            .requiresRestart(false)
            .build());
    final ObjectProperty<TerminalMultiplexer> terminalMultiplexer = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(null))
            .key("terminalMultiplexer")
            .valueClass(TerminalMultiplexer.class)
            .log(false)
            .documentationLink(DocumentationLink.TERMINAL_MULTIPLEXER)
            .build());
    final Property<TerminalExitAction> terminalNormalExitBehavior = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(TerminalExitAction.PAUSE))
            .key("terminalNormalExitBehavior")
            .valueClass(TerminalExitAction.class)
            .build());
    final Property<TerminalExitAction> terminalFailureExitBehavior = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(TerminalExitAction.PAUSE))
            .key("terminalFailureExitBehavior")
            .valueClass(TerminalExitAction.class)
            .build());
    final Property<TerminalSplitStrategy> terminalSplitStrategy = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(TerminalSplitStrategy.BALANCED))
            .key("terminalSplitStrategy")
            .valueClass(TerminalSplitStrategy.class)
            .build());
    final Property<TerminalPrompt> terminalPrompt = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(null))
            .key("terminalPrompt")
            .valueClass(TerminalPrompt.class)
            .log(false)
            .documentationLink(DocumentationLink.TERMINAL_PROMPT)
            .build());
    final ObjectProperty<StartupBehaviour> startupBehaviour = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(StartupBehaviour.GUI))
            .key("startupBehaviour")
            .valueClass(StartupBehaviour.class)
            .requiresRestart(true)
            .build());
    public final BooleanProperty enableGitStorage = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("enableGitStorage")
            .valueClass(Boolean.class)
            .requiresRestart(true)
            .documentationLink(DocumentationLink.SYNC)
            .build());
    final StringProperty storageGitRemote = map(Mapping.builder()
            .property(new GlobalStringProperty(""))
            .key("storageGitRemote")
            .valueClass(String.class)
            .requiresRestart(true)
            .documentationLink(DocumentationLink.SYNC)
            .build());
    final ObjectProperty<SyncMode> syncMode = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(SyncMode.INSTANT))
            .key("syncMode")
            .valueClass(SyncMode.class)
            .requiresRestart(true)
            .documentationLink(DocumentationLink.SYNC_MODE)
            .sync(true)
            .build());
    final ObjectProperty<CloseBehaviour> closeBehaviour = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(CloseBehaviour.QUIT))
            .key("closeBehaviour")
            .valueClass(CloseBehaviour.class)
            .build());
    final ObjectProperty<ExternalEditorType> externalEditor = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("externalEditor")
            .valueClass(ExternalEditorType.class)
            .requiresRestart(false)
            .build());
    final ObjectProperty<UpdateChannel> updateChannel = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(UpdateChannel.ALL))
            .key("updateChannel")
            .valueClass(UpdateChannel.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty encryptAllVaultData = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("encryptAllVaultData")
            .valueClass(Boolean.class)
            .documentationLink(DocumentationLink.ENCRYPT_ALL)
            .sync(true)
            .build());
    final BooleanProperty enableTerminalLogging = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("enableTerminalLogging")
            .valueClass(Boolean.class)
            .documentationLink(DocumentationLink.TERMINAL_LOGGING)
            .build());
    final BooleanProperty enableTerminalStartupBell = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("enableTerminalStartupBell")
            .valueClass(Boolean.class)
            .build());
    final BooleanProperty disableHttpsTlsCheck = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("disableHttpsTlsCheck")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty condenseConnectionDisplay = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("condenseConnectionDisplay")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty showChildCategoriesInParentCategory = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("showChildrenConnectionsInParentCategory")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final Property<HibernateBehaviour> hibernateBehaviour = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("hibernateBehaviour")
            .valueClass(HibernateBehaviour.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty openConnectionSearchWindowOnConnectionCreation = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("openConnectionSearchWindowOnConnectionCreation")
            .valueClass(Boolean.class)
            .documentationLink(DocumentationLink.CONNECTION_SEARCH)
            .build());
    final ObjectProperty<FilePath> downloadsDirectory = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("downloadsDirectory")
            .valueClass(FilePath.class)
            .documentationLink(DocumentationLink.BROWSER_DOWNLOADS)
            .build());
    final BooleanProperty developerMode = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("developerMode")
            .valueClass(Boolean.class)
            .requiresRestart(true)
            .build());
    final BooleanProperty developerDisableUpdateVersionCheck = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("developerDisableUpdateVersionCheck")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty developerForceSshTty = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("developerForceSshTty")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty developerDisableSshTunnelGateways = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("developerDisableSshTunnelGateways")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty developerPrintInitFiles = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("developerPrintInitFiles")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty developerShowSensitiveCommands = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("developerShowSensitiveCommands")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty developerShowOrderIndices = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("developerShowOrderIndices")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty disableSshPinCaching = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("disableSshPinCaching")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final ObjectProperty<SupportedLocale> language = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(SupportedLocale.ENGLISH))
            .key("language")
            .valueClass(SupportedLocale.class)
            .requiresRestart(false)
            .build());
    final ObjectProperty<FilePath> sshAgentSocket = map(Mapping.builder()
            .property(new GlobalObjectProperty<>())
            .key("sshAgentSocket")
            .valueClass(FilePath.class)
            .requiresRestart(false)
            .build());

    final ObjectProperty<FilePath> defaultSshAgentSocket = new SimpleObjectProperty<>();

    final BooleanProperty requireDoubleClickForConnections = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("requireDoubleClickForConnections")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty editFilesWithDoubleClick = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("editFilesWithDoubleClick")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final Property<FileBrowserDateFormat> fileBrowserDateFormat = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(FileBrowserDateFormat.COMPACT))
            .key("fileBrowserDateFormat")
            .valueClass(FileBrowserDateFormat.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty enableFileBrowserTerminalDocking = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("enableFileBrowserTerminalDocking")
            .valueClass(Boolean.class)
            .documentationLink(DocumentationLink.BROWSER_DOCKING)
            .build());
    final BooleanProperty enableConnectionHubTerminalDocking = map(Mapping.builder()
            .property(new GlobalBooleanProperty(true))
            .key("enableConnectionHubTerminalDocking")
            .valueClass(Boolean.class)
            .documentationLink(DocumentationLink.TERMINAL_DOCKING)
            .build());
    final BooleanProperty censorMode = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("censorMode")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty sshVerboseOutput = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("sshVerboseOutput")
            .valueClass(Boolean.class)
            .documentationLink(DocumentationLink.SSH_TROUBLESHOOT)
            .build());
    final ObjectProperty<InPlaceSecretValue> apiKey = map(Mapping.builder()
            .property(new GlobalObjectProperty<>(
                    InPlaceSecretValue.of(UUID.randomUUID().toString())))
            .key("apiKey")
            .valueClass(InPlaceSecretValue.class)
            .requiresRestart(true)
            .log(false)
            .build());
    final BooleanProperty disableApiAuthentication = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("disableApiAuthentication")
            .valueClass(Boolean.class)
            .requiresRestart(false)
            .build());
    final BooleanProperty allowExternalApiRequests = map(Mapping.builder()
            .property(new GlobalBooleanProperty(false))
            .key("allowExternalApiRequests")
            .valueClass(Boolean.class)
            .requiresRestart(true)
            .build());

    @Getter
    private final List<AppPrefsCategory> categories = List.of(
            new AboutCategory(),
            new PersonalizationCategory(),
            new SyncCategory(),
            new VaultAccessCategory(),
            new PasswordManagerCategory(),
            new IdentitiesCategory(),
            new TerminalCategory(),
            new EditorCategory(),
            new RdpCategory(),
            new VncCategory(),
            new SshCategory(),
            new AgentCategory(),
            new McpCategory(),
            new ApiCategory(),
            new ConnectionHubCategory(),
            new FileBrowserCategory(),
            new IconsCategory(),
            new DisplayCategory(),
            new WorkspacesCategory(),
            new SystemCategory(),
            new UpdatesCategory(),
            new HttpProxyCategory(),
            new SecurityCategory(),
            new DeveloperCategory(),
            new TroubleshootCategory(),
            new LinksCategory());

    private final Map<Mapping, OptionsBuilder> customEntries = new LinkedHashMap<>();

    @Getter
    private final Property<AppPrefsCategory> selectedCategory = new GlobalObjectProperty<>(categories.getFirst());

    private final PrefsHandler extensionHandler = new PrefsHandlerImpl();

    private AppPrefs() {
        httpProxy.addListener((observable, oldValue, newValue) -> {
            // Values set while loading don't come from the user
            if (!localInitialized || newValue == null) {
                return;
            }

            var channel = updateChannel().getValue();
            if (channel.isEnabled()) {
                ThreadHelper.runFailableAsync(() -> {
                    AppDistributionType.get().getUpdateHandler().refreshUpdateCheck(false, channel);
                });
            }
        });
    }

    public boolean canSaveLocal() {
        return localInitialized;
    }

    public ObservableValue<Integer> backgroundSessionInactivityTimeout() {
        return backgroundSessionInactivityTimeout;
    }

    public ObservableBooleanValue useExternalNetcatForProxies() {
        return useExternalNetcatForProxies;
    }

    public ObservableValue<Boolean> disableHttpsTlsCheck() {
        return disableHttpsTlsCheck;
    }

    public ObservableBooleanValue developerShowOrderIndices() {
        return developerShowOrderIndices;
    }

    public ObservableBooleanValue hideVaultEntryNames() {
        return hideVaultEntryNames;
    }

    public ObservableValue<TerminalSplitStrategy> terminalSplitStrategy() {
        return terminalSplitStrategy;
    }

    public ObservableStringValue notesTemplate() {
        return notesTemplate;
    }

    public BooleanProperty disableHardwareAcceleration() {
        return disableHardwareAcceleration;
    }

    public ObservableBooleanValue enableTerminalStartupBell() {
        return enableTerminalStartupBell;
    }

    public ObservableBooleanValue preferTerminalTabs() {
        return preferTerminalTabs;
    }

    public ObservableValue<List<SystemIconSource>> getIconSources() {
        return iconSources;
    }

    public ObservableValue<List<IdentityMode>> identityModes() {
        return identityModes;
    }

    public ObservableValue<TerminalPrompt> terminalPrompt() {
        return terminalPrompt;
    }

    public ObservableValue<SidebarLocation> sidebarLocation() {
        return sidebarLocation;
    }

    public ObservableValue<UUID> terminalProxy() {
        return terminalProxy;
    }

    public ObservableValue<TerminalExitAction> terminalNormalExitBehavior() {
        return terminalNormalExitBehavior;
    }

    public ObservableValue<TerminalExitAction> terminalFailureExitBehavior() {
        return terminalFailureExitBehavior;
    }

    public ObservableValue<FilePath> sshAgentSocket() {
        return sshAgentSocket;
    }

    public ObservableValue<FilePath> defaultSshAgentSocket() {
        return defaultSshAgentSocket;
    }

    public ObservableBooleanValue preferMonochromeIcons() {
        return preferMonochromeIcons;
    }

    public ObservableBooleanValue editFilesWithDoubleClick() {
        return editFilesWithDoubleClick;
    }

    public ObservableValue<FileBrowserDateFormat> fileBrowserDateFormat() {
        return fileBrowserDateFormat;
    }

    public ObservableBooleanValue sshVerboseOutput() {
        return sshVerboseOutput;
    }

    public ObservableValue<SyncMode> syncMode() {
        return syncMode;
    }

    public ObservableBooleanValue censorMode() {
        return censorMode;
    }

    public ObservableBooleanValue requireDoubleClickForConnections() {
        return requireDoubleClickForConnections;
    }

    public ObservableBooleanValue enableFileBrowserTerminalDocking() {
        return enableFileBrowserTerminalDocking;
    }

    public ObservableBooleanValue enableConnectionHubTerminalDocking() {
        return enableConnectionHubTerminalDocking;
    }

    public ObservableBooleanValue disableSshPinCaching() {
        return disableSshPinCaching;
    }

    public ObservableBooleanValue focusWindowOnNotifications() {
        return focusWindowOnNotifications;
    }

    public ObservableValue<AppTheme> theme() {
        return theme;
    }

    public ObservableBooleanValue developerPrintInitFiles() {
        return developerPrintInitFiles;
    }

    public ObservableBooleanValue developerShowSensitiveCommands() {
        return developerShowSensitiveCommands;
    }

    public ObservableValue<UpdateChannel> updateChannel() {
        return updateChannel;
    }
    public ObservableBooleanValue enableTerminalLogging() {
        return enableTerminalLogging;
    }

    public ObservableValue<InPlaceSecretValue> apiKey() {
        return apiKey;
    }

    public String apiKeyString() {
        var v = apiKey.get();
        return v != null ? v.getSecretValue() : null;
    }

    public ObservableValue<HttpProxy> httpProxy() {
        return httpProxy;
    }

    public ObservableValue<String> noProxyList() {
        return noProxyList;
    }

    public ObservableBooleanValue disableApiAuthentication() {
        return disableApiAuthentication;
    }

    public ObservableBooleanValue allowExternalApiRequests() {
        return allowExternalApiRequests;
    }

    public ObservableBooleanValue enableHttpApi() {
        return enableHttpApi;
    }

    public ObservableBooleanValue enableMcpServer() {
        return enableMcpServer;
    }

    public ObservableValue<String> mcpAdditionalContext() {
        return mcpAdditionalContext;
    }

    public ObservableBooleanValue pinLocalMachineOnStartup() {
        return pinLocalMachineOnStartup;
    }

    public ObservableValue<PasswordManager<?>> passwordManager() {
        return passwordManager;
    }

    public ObservableValue<TerminalMultiplexer> terminalMultiplexer() {
        return terminalMultiplexer;
    }

    @SuppressWarnings("unused")
    public ObservableValue<ShellScript> terminalInitScript() {
        return terminalInitScript;
    }

    public ObservableValue<SupportedLocale> language() {
        return language;
    }

    public ObservableBooleanValue dontAutomaticallyStartVmSshServer() {
        return dontAutomaticallyStartVmSshServer;
    }

    public ObservableBooleanValue dontAcceptNewHostKeys() {
        return dontAcceptNewHostKeys;
    }

    public ObservableBooleanValue performanceMode() {
        return performanceMode;
    }

    public ObservableBooleanValue reduceColorAccents() {
        return reduceColorAccents;
    }

    public ObservableBooleanValue limitedTouchscreenMode() {
        return limitedTouchscreenMode;
    }

    public ObservableValue<Boolean> useSystemFont() {
        return useSystemFont;
    }

    public ReadOnlyProperty<Integer> uiScale() {
        return uiScale;
    }

    public ReadOnlyBooleanProperty clearTerminalOnInit() {
        return clearTerminalOnInit;
    }

    public ObservableValue<ShellDialect> localShellDialect() {
        return localShellDialect;
    }

    public ObservableValue<HibernateBehaviour> hibernateBehaviour() {
        return hibernateBehaviour;
    }

    public ObservableValue<Boolean> alwaysConfirmElevation() {
        return alwaysConfirmElevation;
    }

    public ObservableBooleanValue dontCachePasswords() {
        return dontCachePasswords;
    }

    public ObservableBooleanValue enableGitStorage() {
        return enableGitStorage;
    }

    public ObservableStringValue storageGitRemote() {
        return storageGitRemote;
    }

    public ObservableBooleanValue encryptAllVaultData() {
        return encryptAllVaultData;
    }

    public ObservableBooleanValue condenseConnectionDisplay() {
        return condenseConnectionDisplay;
    }

    public ObservableBooleanValue showChildCategoriesInParentCategory() {
        return showChildCategoriesInParentCategory;
    }

    public ObservableBooleanValue openConnectionSearchWindowOnConnectionCreation() {
        return openConnectionSearchWindowOnConnectionCreation;
    }

    public ReadOnlyProperty<CloseBehaviour> closeBehaviour() {
        return closeBehaviour;
    }

    public ReadOnlyProperty<ExternalEditorType> externalEditor() {
        return externalEditor;
    }

    public ReadOnlyProperty<StartupBehaviour> startupBehaviour() {
        return startupBehaviour;
    }

    public ObservableValue<ExternalTerminalType> terminalType() {
        return terminalType;
    }

    public ObservableValue<ExternalRdpClient> rdpClientType() {
        return rdpClientType;
    }

    public ObservableValue<ExternalAgent> agent() {
        return agent;
    }

    public ObservableValue<UUID> agentProxy() {
        return agentProxy;
    }

    public ObservableValue<FilePath> downloadsDirectory() {
        return downloadsDirectory;
    }

    public ObservableValue<Boolean> developerMode() {
        return AppProperties.get().isDeveloperMode() ? new ReadOnlyBooleanWrapper(true) : developerMode;
    }

    public ObservableDoubleValue windowOpacity() {
        return windowOpacity;
    }

    public ObservableBooleanValue saveWindowLocation() {
        return saveWindowLocation;
    }

    public ObservableBooleanValue developerDisableUpdateVersionCheck() {
        return developerDisableUpdateVersionCheck;
    }

    public ObservableBooleanValue developerForceSshTty() {
        return developerForceSshTty;
    }

    public ObservableBooleanValue developerDisableSshTunnelGateways() {
        return developerDisableSshTunnelGateways;
    }

    @SuppressWarnings("unchecked")
    private <T> T map(Mapping m) {
        mapping.add(m);
        m.property.addListener((observable, oldValue, newValue) -> {
            var running = AppOperationMode.get() == AppOperationMode.GUI;
            if (running && m.requiresRestart) {
                AppPrefs.get().requiresRestart.set(true);
            }
        });
        return (T) m.getProperty();
    }

    public <T> void setFromExternal(ObservableValue<T> prop, T newValue) {
        var writable = (Property<T>) prop;

        // Prior to GUI init, we can set whatever we like
        if (AppLayoutModel.get() == null) {
            writable.setValue(newValue);
            return;
        }

        PlatformThread.runLaterIfNeededBlocking(() -> {
            writable.setValue(newValue);
        });

        if (mapping.stream().anyMatch(m -> m.property == prop)) {
            save();
        }
    }

    private void fixLocalValues() {
        uiScale.setValue(AppDisplayScale.snapUiScale(uiScale.getValue()));

        passwordManager.setValue(passwordManager.getValue() != null ? passwordManager.getValue().validated() : null);

        if (AppDistributionType.get() == AppDistributionType.WEBTOP) {
            performanceMode.setValue(true);
        } else if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("server")) {
            performanceMode.setValue(true);
        }

        if (!AppProperties.get().isDevelopmentEnvironment()) {
            developerForceSshTty.setValue(false);
            developerDisableSshTunnelGateways.setValue(false);
        }

        if (useLocalFallbackShell.get()) {
            localShellDialect.setValue(
                    ProcModuleProvider.get().getAvailableLocalDialects().get(1));
            useLocalFallbackShell.set(false);
        }

        if (localShellDialect.getValue() == null
                || !ProcModuleProvider.get().getAvailableLocalDialects().contains(localShellDialect.getValue())) {
            localShellDialect.setValue(
                    ProcModuleProvider.get().getAvailableLocalDialects().getFirst());
        }

        if (sshVerboseOutput.get()) {
            sshVerboseOutput.set(false);
        }

        if (hibernateBehaviour.getValue() != null
                && !hibernateBehaviour.getValue().isAvailable()) {
            hibernateBehaviour.setValue(null);
        }

        // Prior to 25.5, enabling the MCP server also enabled the HTTP API, so it might not have been enabled on purpose
        if (!AppCache.getBoolean("httpApiReset", false)) {
            if (enableMcpServer.get() && enableHttpApi.get()) {
                enableHttpApi.set(false);
                // Otherwise, the old value would be loaded again if we don't exit properly
                save();
            }
            AppCache.update("httpApiReset", true);
        }

        if (AppDistributionType.get() == AppDistributionType.WEBTOP) {
            if ("true".equalsIgnoreCase(System.getenv("XPIPE_API_SERVER"))) {
                enableHttpApi.set(true);
                allowExternalApiRequests.set(true);
            }
        }

        if (AppDistributionType.get() == AppDistributionType.WEBTOP) {
            startupBehaviour.set(StartupBehaviour.GUI);
        }

        if (updateChannel.getValue() == null) {
            updateChannel.setValue(UpdateChannel.ALL);
        }

        PrefsProvider.getAll().forEach(prov -> prov.fixLocalValues());
    }

    public void initDefaultValues() {
        externalEditor.setValue(ExternalEditorType.determineDefault(externalEditor.get()));
        terminalType.set(ExternalTerminalType.determineDefault(terminalType.get()));
        rdpClientType.setValue(ExternalRdpClient.determineDefault(rdpClientType.get()));
        spiceClient.setValue(ExternalSpiceClient.determineDefault(spiceClient.getValue()));
        agent.setValue(ExternalAgent.determineDefault(agent.getValue()));
        passwordManager.setValue(PasswordManager.determineDefault(passwordManager.getValue()));
        initDefaultSshAgentSocket();

        // We don't want to set a multiplexer by default really
        // terminalMultiplexer.setValue(TerminalMultiplexer.determineDefault(terminalMultiplexer.getValue()));

        PrefsProvider.getAll().forEach(prov -> prov.initDefaultValues());
    }

    private void initDefaultSshAgentSocket() {
        if (OsType.ofLocal() == OsType.WINDOWS) {
            return;
        }

        try {

            // On Linux and macOS, we prefer the shell variable compared to any global env variable
            // as the one is set by default and might not be the right one
            // This happens for example with homebrew ssh
            var shellVariable = LocalShell.getShell().view().getEnvironmentVariable("SSH_AUTH_SOCK");
            if (shellVariable.isPresent()
                    && PasswordManager.isPasswordManagerSshAgent(shellVariable.get())) {
                shellVariable = Optional.empty();
            }

            var envVariable = System.getenv("SSH_AUTH_SOCK");
            if (envVariable != null
                    && PasswordManager.isPasswordManagerSshAgent(envVariable)) {
                envVariable = null;
            }

            var socketEnvVariable = shellVariable.isEmpty() ? envVariable : shellVariable.get();
            defaultSshAgentSocket.setValue(FilePath.parse(socketEnvVariable));
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
    }

    public OptionsBuilder getCustomOptions(String id) {
        return customEntries.entrySet().stream()
                .filter(e -> e.getKey().getKey().equals(id))
                .findFirst()
                .map(Map.Entry::getValue)
                .orElseThrow();
    }

    private void loadLocal() {
        var handler = new AppPrefsStorageHandler(
                AppProperties.get().getDataDir().resolve("settings").resolve("preferences.json"));
        handler.load();

        for (Mapping value : mapping) {
            if (value.isSync()) {
                continue;
            }

            loadValue(handler, value);
        }

        migrateUpdateChannel(handler);
    }

    // Prior to 25, there were two toggles instead of a channel. Both were enabled by default
    private void migrateUpdateChannel(AppPrefsStorageHandler handler) {
        if (handler.hasKey("updateChannel")) {
            return;
        }

        var type = TypeFactory.createDefaultInstance().constructType(Boolean.class);
        Boolean automatic = handler.loadObject("automaticallyCheckForUpdates", type, null, false);
        Boolean security = handler.loadObject("checkForSecurityUpdates", type, null, false);
        if (automatic == null && security == null) {
            return;
        }

        var channel = !Boolean.FALSE.equals(automatic)
                ? UpdateChannel.ALL
                : !Boolean.FALSE.equals(security) ? UpdateChannel.SECURITY : UpdateChannel.NONE;
        updateChannel.setValue(channel);
    }

    private Path getNotesFile() {
        return AppProperties.get().getDataDir().resolve("storage").resolve("notes.md");
    }

    private FileTime readModifiedTime(Path file) {
        try {
            return Files.exists(file) ? Files.getLastModifiedTime(file) : null;
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().expected().handle();
            return null;
        }
    }

    public synchronized void loadSynced() {
        loadSyncedValues();
        loadNotes();
    }

    private void loadSyncedValues() {
        var modified = readModifiedTime(DataStorage.getStorageDirectory().resolve("preferences.json"));
        if (syncInitialized && Objects.equals(modified, syncedFileModifiedTime)) {
            return;
        }
        syncedFileModifiedTime = modified;

        var handler =
                new AppPrefsStorageHandler(DataStorage.getStorageDirectory().resolve("preferences.json"));
        handler.load();

        var initialLoad = !syncedValuesLoaded;
        syncedValuesLoaded = true;
        applyLoadedValue(() -> {
            var restart = false;
            for (Mapping m : mapping) {
                if (!m.isSync()) {
                    continue;
                }

                var changed = loadValue(handler, m);
                restart |= changed && m.isRequiresRestart();
            }

            // The property listener only covers changes while the GUI is running, not e.g. the pull on startup
            if (restart && !initialLoad) {
                requiresRestart.set(true);
            }
        });
    }

    private void applyLoadedValue(Runnable apply) {
        // The initial load has to be applied immediately
        // Later on, values bound to the GUI have to be changed on the platform thread
        if (syncInitialized && PlatformThread.canRunPlatform()) {
            PlatformThread.runLaterIfNeeded(apply);
        } else {
            apply.run();
        }
    }

    private void loadNotes() {
        var file = getNotesFile();
        var modified = readModifiedTime(file);
        if (syncInitialized && Objects.equals(modified, notesFileModifiedTime)) {
            return;
        }
        notesFileModifiedTime = modified;

        if (modified == null) {
            return;
        }

        String content;
        try {
            content = Files.readString(file);
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return;
        }

        applyLoadedValue(() -> notesTemplate.set(content));
    }

    @SuppressWarnings("unchecked")
    private <T> boolean loadValue(AppPrefsStorageHandler handler, Mapping value) {
        // A missing key keeps the current value
        T current = (T) value.getProperty().getValue();
        Property<T> property = (Property<T>) value.getProperty();
        var val = handler.loadObject(value.getKey(), value.getValueType(), current, value.isLog());
        property.setValue(val);
        return !Objects.equals(current, val);
    }

    public synchronized void save() {
        if (localInitialized) {
            var localHandler = new AppPrefsStorageHandler(
                    AppProperties.get().getDataDir().resolve("settings").resolve("preferences.json"));

            for (Mapping m : mapping) {
                if (m.isSync()) {
                    continue;
                }

                localHandler.updateObject(m.getKey(), m.getProperty().getValue(), m.getValueType());
            }

            localHandler.save();
        }

        if (syncInitialized) {
            var syncFile = DataStorage.getStorageDirectory().resolve("preferences.json");
            var syncHandler = new AppPrefsStorageHandler(syncFile);

            for (Mapping m : mapping) {
                if (!m.isSync()) {
                    continue;
                }

                syncHandler.updateObject(m.getKey(), m.getProperty().getValue(), m.getValueType());
            }

            syncHandler.save();
            syncedFileModifiedTime = readModifiedTime(syncFile);

            var notes = notesTemplate.get();
            if (notes != null) {
                try {
                    Files.writeString(getNotesFile(), notes);
                    notesFileModifiedTime = readModifiedTime(getNotesFile());
                } catch (Exception e) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            }
        }
    }

    public void selectCategory(String id) {
        var found = categories.stream()
                .filter(appPrefsCategory -> appPrefsCategory.getId().equals(id))
                .findFirst();
        found.ifPresent(appPrefsCategory -> {
            PlatformThread.runLaterIfNeeded(() -> {
                if (AppLayoutModel.get().isSettingsActive()) {
                    var l = AppDialog.getCurrentModalOverlays();
                    l.forEach(overlay -> overlay.close());
                }

                AppLayoutModel.get().selectSettings();

                GlobalTimer.delay(
                        () -> {
                            Platform.runLater(() -> {
                                // Reset scroll in case the target category is already somewhat in focus
                                selectedCategory.setValue(null);
                                selectedCategory.setValue(appPrefsCategory);
                            });
                        },
                        Duration.ofMillis(100));
            });
        });
    }

    public Mapping getMapping(Object property) {
        return mapping.stream().filter(m -> m.property == property).findFirst().orElseThrow();
    }

    @Value
    @Builder
    @AllArgsConstructor
    public static class Mapping {

        String key;
        Property<?> property;
        JavaType valueType;
        boolean sync;
        boolean requiresRestart;
        String licenseFeatureId;

        @Builder.Default
        boolean log = true;

        DocumentationLink documentationLink;

        public static class MappingBuilder {

            MappingBuilder valueClass(Class<?> clazz) {
                this.valueType(TypeFactory.createDefaultInstance().constructType(clazz));
                return this;
            }
        }
    }

    @Getter
    private class PrefsHandlerImpl implements PrefsHandler {

        @Override
        public <T> void addSetting(
                String id,
                JavaType t,
                Property<T> property,
                OptionsBuilder builder,
                boolean requiresRestart,
                boolean log) {
            var m = Mapping.builder()
                    .key(id)
                    .property(property)
                    .valueType(t)
                    .requiresRestart(requiresRestart)
                    .log(log)
                    .build();
            customEntries.put(m, builder);
            map(m);
        }
    }
}
