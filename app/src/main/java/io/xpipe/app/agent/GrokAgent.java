package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.SystemState;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.OsType;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@Builder
@Jacksonized
@JsonTypeName("grokCli")
public class GrokAgent extends McpCliAgent {

    @Override
    public String getExecutable() {
        return "grok";
    }

    @Override
    public String getWebsite() {
        return "https://grok.com/build";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.GROK);
    }

    @Override
    public boolean supportsLocalSandbox() {
        // The sandbox is only enforced on Linux and macOS
        if (!AgentProxyManager.isProxyConfigured()) {
            return OsType.ofLocal() != OsType.WINDOWS && !isLocalSandboxUnavailable();
        }

        // The OS of a proxy is only known once it has been connected to, which is usually not a Windows system
        return DataStorage.get()
                .getStoreEntryIfPresent(AppPrefs.get().agentProxy().getValue())
                .map(e -> !(e.getStorePersistentState() instanceof SystemState s) || s.getOsType() != OsType.WINDOWS)
                .orElse(true);
    }

    private boolean isLocalSandboxUnavailable() {
        // The sandbox needs bubblewrap to create read-only mounts and refuses to start without them.
        // The webtop container can't create namespaces and only has a proot-based bwrap replacement that emulates mounts
        return AppDistributionType.get() == AppDistributionType.WEBTOP;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // Grok reads the AGENTS.md file of the working directory as project instructions
        host.writeFile(createSystemPrompt(configuration), "AGENTS.md");
        host.writeFile(createProjectConfig(configuration), ".grok", "config.toml");

        var command = CommandBuilder.of().add(getExecutable()).add("--trust");
        if (host.supportsLocalSandbox()
                && host.getShellControl().getOsType() != OsType.WINDOWS
                && (host.getProxy() != null || !isLocalSandboxUnavailable())) {
            // Restrict local file access to the working directory
            command.add("--sandbox", "strict");
        }
        command
                // Subagents might not be bound by the tool restrictions
                .add("--no-subagents")
                .add("--disallowed-tools")
                .addQuoted(String.join(
                        ",",
                        "run_terminal_cmd",
                        "read_file",
                        "search_replace",
                        "hashline_edit",
                        "apply_patch",
                        "edit_notebook",
                        "write",
                        "delete_file",
                        "grep",
                        "glob",
                        "list_dir"));
        for (var tool : getAllowedTools(configuration)) {
            command.add("--allow").addQuoted(getMcpToolPermissionName(configuration, tool));
        }
        if (configuration.getInitialPrompt() != null) {
            command.addLiteral(configuration.getInitialPrompt());
        }
        return command;
    }

    private String createProjectConfig(AgentLaunchConfig configuration) {
        var server = getMcpServerName(configuration);
        return """
               [title]
               enabled = false

               [mcp_servers.%s]
               url = "%s"
               enabled = true
               tool_timeout_sec = 31536000

               [mcp_servers.%s.headers]
               %s = "%s"
               """
                .formatted(
                        server,
                        getMcpUrl(),
                        server,
                        AppMcpServer.APPROVED_SESSION_HEADER,
                        getApprovedSession(configuration));
    }
}
