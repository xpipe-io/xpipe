package io.xpipe.app.agent;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.process.SystemState;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.RawShellSessionStore;
import io.xpipe.app.terminal.TerminalLaunch;
import io.xpipe.app.util.FailableConsumer;
import io.xpipe.app.util.OsType;

import java.util.UUID;

public class AgentLauncher {

    public static boolean isInteractionDisabled(DataStoreEntry entry) {
        return Boolean.TRUE.equals(
                DataStorage.get().getEffectiveCategoryConfig(entry).getDisableAgentInteraction());
    }

    public static void launch(AgentLaunchConfig configuration) throws Exception {
        launch(configuration, TerminalLaunch::launch);
    }

    public static void launch(AgentLaunchConfig configuration, FailableConsumer<TerminalLaunch, Exception> launcher)
            throws Exception {
        var agent = AppPrefs.get().agent().getValue();
        if (agent == null) {
            return;
        }

        for (var entry : configuration.getEntries()) {
            if (isInteractionDisabled(entry)) {
                throw ErrorEventFactory.expected(new IllegalStateException(AppI18n.get(
                        "agentInteractionDisabled", DataStorage.get().getStoreEntryDisplayName(entry))));
            }
        }

        // Before connecting to the systems, so that any login prompts are not in vain
        agent.checkLaunchable();

        // The shell sessions that are started here already belong to the agent session
        var mcpSession = UUID.randomUUID();
        TerminalLaunch launch;
        try {
            var config = configuration.toBuilder().mcpSession(mcpSession).build();
            launch = agent.prepareLaunch(resolveSystems(agent, config));
        } catch (Exception e) {
            AppBeaconServer.get().getCache().closeShellSessions(mcpSession);
            throw e;
        }

        try {
            launcher.accept(launch);
        } catch (Exception e) {
            AgentSessionTracker.revoke(launch.getRequest());
            throw e;
        }
    }

    private static AgentLaunchConfig resolveSystems(ExternalAgent agent, AgentLaunchConfig configuration)
            throws Exception {
        var builder = configuration.toBuilder().clearSystemInfo();
        for (var entry : configuration.getEntries()) {
            builder.systemInfo(entry.getUuid(), resolveSystemInfo(configuration, entry));
        }

        // A connection check would only delay the first instructions of the user if the agent can't run it right away
        var config = builder.build();
        if (config.isCheckConnection() && agent.supportsInitialPromptTools()) {
            config = config.toBuilder()
                    .initialPrompt(AgentPrompts.createCheckConnectionPrompt(config))
                    .build();
        }
        return config;
    }

    // Systems without a regular shell, e.g. network devices, are only used through an interactive session
    // to their command line, which is opened when the agent is launched
    private static AgentLaunchConfig.SystemInfo resolveSystemInfo(AgentLaunchConfig configuration, DataStoreEntry entry)
            throws Exception {
        var state = entry.getStorePersistentState() instanceof SystemState s ? s : null;
        var info = AgentLaunchConfig.SystemInfo.builder().osName(state != null ? state.getOsName() : null);
        if (configuration.getRawShellSessions().containsKey(entry.getUuid())) {
            return info.build();
        }

        // A limited system might have never been connected to successfully, so its dialect might not be known
        var knownDialect = entry.getStore() instanceof RawShellSessionStore s && s.requiresRawShellSession()
                ? ShellDialects.DISABLED_INTERACTION
                : state != null ? state.getShellDialect() : null;
        if (knownDialect != null && !knownDialect.getDumbMode().supportsAnyPossibleInteraction()) {
            return info.shellDialect(knownDialect).build();
        }

        // Connect upfront so that any credential prompts are handled here and the MCP tools can reuse the session
        var cache = AppBeaconServer.get().getCache();
        var sc = cache.getOrStart(entry.ref(), configuration.getMcpSession(), true).getControl();
        info.osName(sc.getOsName()).shellDialect(sc.getShellDialect());
        if (!sc.getShellDialect().getDumbMode().supportsAnyPossibleInteraction()) {
            cache.removeAndCloseShellSession(entry.getUuid(), configuration.getMcpSession());
            return info.build();
        }

        return info.user(sc.view().user())
                .regularShell(true)
                .windows(sc.getOsType() == OsType.WINDOWS)
                .sudo(hasSudoEnvironment(entry) && canElevate(sc))
                .build();
    }

    // The identity of the system might have changed since the sudo environment was created, e.g. to one without a
    // password. Whether the password is accepted only shows with the first sudo command, which reports a failure
    private static boolean canElevate(ShellControl sc) throws Exception {
        if (sc.getOsType() == OsType.WINDOWS) {
            return false;
        }

        if (sc.view().isRoot()) {
            return true;
        }

        var sudoCache = sc.getSudoCache();
        if (sudoCache.getSudoExecutable().isEmpty()) {
            return false;
        }

        if (!sudoCache.requiresPassword(null)) {
            return true;
        }

        var handler = sc.getElevationHandler();
        return handler != null && handler.getSecretRef() != null;
    }

    // The same lookup as when opening a directory as root, which reuses an existing sudo environment of the system
    private static boolean hasSudoEnvironment(DataStoreEntry entry) {
        var elevated = ProcModuleProvider.get().elevated(entry.ref()).getStore();
        return DataStorage.get().getStoreEntryIfPresent(elevated, false).isPresent();
    }
}
