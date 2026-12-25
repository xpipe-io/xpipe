package io.xpipe.app.agent;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.NotInPathExceptionBuilder;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.process.ShellTemp;
import io.xpipe.app.store.LocalStore;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.terminal.TerminalExitBehavior;
import io.xpipe.app.terminal.TerminalLaunch;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.LombokHelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public abstract class McpCliAgent implements ExternalAgent, ExternalApplicationType.PathApplication {

    @Override
    public boolean detach() {
        return false;
    }

    @Override
    public void checkLaunchable() throws Exception {
        if (AppMcpServer.get() == null) {
            throw ErrorEventFactory.expected(new IllegalStateException("The MCP server is not initialized yet"));
        }

        var proxy = AgentProxyManager.getProxy().orElse(null);
        var sc = AgentProxyManager.getShellControl(proxy);
        var available = proxy != null ? sc.view().isInPath(getExecutable(), false) : isAvailable();
        if (!available) {
            throw NotInPathExceptionBuilder.of(sc, getExecutable())
                    .displayName(getDisplayName().getValue())
                    .connection(proxy != null ? proxy.get() : null)
                    .build();
        }
    }

    @Override
    public TerminalLaunch prepareLaunch(AgentLaunchConfig configuration) throws Exception {
        var proxy = AgentProxyManager.getProxy().orElse(null);
        var sc = AgentProxyManager.getShellControl(proxy);
        if (proxy != null) {
            AgentProxyManager.prepareMcpAccess(proxy, sc);
            // Proxies are not cleaned up on startup as that would require connecting to them
            for (var c : ExternalAgent.getClasses()) {
                ((ExternalAgent) LombokHelper.build(c)).prepareProxy(proxy);
            }
        }

        var agentDir = proxy != null
                ? ShellTemp.getSubDirectory(sc, "agents", getExecutable())
                : FilePath.of(AppProperties.get().getDataDir().resolve("agents", getExecutable()));
        var request = UUID.randomUUID();
        // Agents keep their session history per working directory, so it has to be separate for each system
        var dir = AgentSessionTracker.claimDirectory(request, agentDir, configuration.getId().toString());
        try {
            sc.view().mkdir(dir);
            var host = new AgentHost(proxy, dir);

            var entries = configuration.getEntries().stream()
                    .map(DataStoreEntry::getUuid)
                    .collect(Collectors.toSet());
            var mcpSession = configuration.getMcpSession();
            AppMcpServer.get().approveSession(mcpSession, entries, getAllowedTools(configuration));
            var initialPrompt = configuration.getInitialPrompt();
            String initialTask = null;
            if (initialPrompt != null && !supportsInitialPromptTools()) {
                initialTask = initialPrompt;
                initialPrompt = null;
            }
            // A cmd command line can't contain line breaks, not even in quotes
            if (initialPrompt != null && sc.getShellDialect() == ShellDialects.CMD) {
                initialPrompt = initialPrompt.replaceAll("\\s*\\R\\s*", " ");
            }
            var config = configuration.toBuilder()
                    .host(host)
                    .initialPrompt(initialPrompt)
                    .initialTask(initialTask)
                    .build();
            AgentSessionTracker.track(request, mcpSession, config.getEntries(), () -> onSessionClosed(config));

            // The tutorial explains the separation from the local system, which doesn't apply to the local machine itself
            var showTutorial = config.isShowTutorial()
                    && !config.getEntries().stream().allMatch(e -> e.getStore() instanceof LocalStore)
                    && !AppCache.getBoolean("agentTutorialShown", false);
            var command = createCommand(openInteractiveSessions(config), host);
            // The agent directory might be located inside a git repository, which agents would treat as the project
            command.fixedEnvironment("GIT_CEILING_DIRECTORIES", agentDir.toString());
            var lines = new ArrayList<String>();
            lines.add(sc.getShellDialect().getCdCommand(dir.toString()));
            if (showTutorial) {
                lines.add(sc.getShellDialect().getEchoCommand(createTutorial(config), false));
                // The agent interfaces might clear the screen, so the tutorial has to be confirmed first
                lines.add(sc.getShellDialect().getWaitForEnterCommand());
                // The agent might take a while to start, so show that the input was received
                lines.add(sc.getShellDialect()
                        .getEchoCommand(AppI18n.get("agentStarting", getDisplayName().getValue()), false));
            }
            lines.add(command.buildFull(sc));
            var launch = TerminalLaunch.builder()
                    .entry(config.isMultiSystem() ? null : config.getEntries().getFirst())
                    // A single system is already named by its entry
                    .title(config.isMultiSystem() ? config.getShortDisplayName() : null)
                    .request(request)
                    .command(sc.command(ShellScript.lines(lines)))
                    // The exit behavior settings are meant for shell sessions. Quitting the agent should close the
                    // terminal, but a failing agent should stay open so the error can be read
                    .exitBehavior(TerminalExitBehavior.pauseOnFailure())
                    .build();
            if (showTutorial) {
                AppCache.update("agentTutorialShown", true);
            }
            return launch;
        } catch (Exception e) {
            AgentSessionTracker.revoke(request);
            throw e;
        }
    }

    // The sessions belong to the approved MCP session, so they are stopped once the agent session ends
    private AgentLaunchConfig openInteractiveSessions(AgentLaunchConfig config) throws Exception {
        var builder = config.toBuilder().clearSystemInfo();
        for (var entry : config.getEntries()) {
            var info = config.getSystemInfo().get(entry.getUuid());
            if (info != null && info.isInteractiveOnly()) {
                var id = ProcModuleProvider.get().startMcpInteractiveSession(
                        entry.ref(), config.getRawShellSessions().get(entry.getUuid()), config.getMcpSession());
                info = info.toBuilder().interactiveSessionId(id).build();
            }
            if (info != null) {
                builder.systemInfo(entry.getUuid(), info);
            }
        }
        return builder.build();
    }

    private String createTutorial(AgentLaunchConfig configuration) {
        return AppI18n.get(
                        configuration.isMultiSystem() ? "agentTutorialMulti" : "agentTutorial",
                        getDisplayName().getValue(),
                        configuration.getDisplayName())
                + "\n\n" + AppI18n.get("agentTutorialContinue");
    }

    protected void onSessionClosed(AgentLaunchConfig configuration) {}

    protected abstract CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host)
            throws Exception;

    // Relaxes the local isolation to the extent that the agent needs to use its own memories and skills
    public boolean isRelaxIsolation() {
        return false;
    }

    public boolean isWebAccess() {
        return false;
    }

    protected boolean useUniqueMcpServerName() {
        return false;
    }

    protected String getMcpServerName(AgentLaunchConfig configuration) {
        if (!useUniqueMcpServerName()) {
            return AppNames.ofCurrent().getKebapName();
        }

        // Use a name per set of systems that can't conflict with any other configured server
        return AppNames.ofCurrent().getKebapName() + "-"
                + configuration.getId().toString().substring(0, 8);
    }

    protected String getMcpToolPermissionName(AgentLaunchConfig configuration, String tool) {
        // The common permission rule format for MCP tools
        return "mcp__" + getMcpServerName(configuration) + "__" + tool;
    }

    protected String getMcpUrl() {
        return "http://127.0.0.1:" + AppBeaconServer.get().getPort() + "/mcp";
    }

    protected Set<String> getAllowedTools(AgentLaunchConfig configuration) {
        // The whole session works with the one interactive session that is opened when the agent is launched
        if (configuration.isAllInteractiveOnly()) {
            return Set.of("help", "get_async_command_status", "send_async_command_input", "get_credentials");
        }

        // Only tools that operate on the target system, not e.g. the general API access
        var tools = new HashSet<>(Set.of(
                "help",
                "read_file",
                "list_files",
                "find_file",
                "get_file_info",
                "create_file",
                "write_file",
                "create_directory",
                "run_command",
                "run_async_command",
                "get_async_command_status",
                "send_async_command_input",
                "stop_async_command"));
        if (configuration.isMultiSystem()) {
            tools.add("transfer_file");
        }
        // Logins in interactive sessions can use the stored credentials
        if (configuration.isAnyInteractiveOnly()) {
            tools.add("get_credentials");
        }
        return Set.copyOf(tools);
    }

    protected String getApprovedSession(AgentLaunchConfig configuration) {
        return configuration.getMcpSession().toString();
    }

    protected String createSystemPrompt(AgentLaunchConfig configuration) {
        var prompt = AgentPrompts.createSystemPrompt(
                configuration, getMcpServerName(configuration), getAllowedTools(configuration));
        return prompt
                + (isRelaxIsolation() ? AgentPrompts.createMemoryPrompt() : "")
                + (isWebAccess() ? AgentPrompts.createWebPrompt() : "");
    }
}
