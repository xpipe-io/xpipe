package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.SystemState;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.OsType;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@Value
@EqualsAndHashCode(callSuper = false)
@Builder
@Jacksonized
@JsonTypeName("grokCli")
public class GrokAgent extends McpCliAgent {

    boolean relaxIsolation;
    boolean webAccess;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<GrokAgent> property) {
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        var webAccess = new SimpleBooleanProperty(property.getValue().isWebAccess());
        return new OptionsBuilder()
                .nameAndDescription("agentRelaxIsolation")
                .addToggle(relaxIsolation)
                .nameAndDescription("agentWebAccess")
                .addToggle(webAccess)
                .bind(
                        () -> GrokAgent.builder()
                                .relaxIsolation(relaxIsolation.get())
                                .webAccess(webAccess.get())
                                .build(),
                        property);
    }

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
            // Restrict local file access to the working directory. Memories are stored in the Grok home directory,
            // which is only writable with the workspace profile
            command.add("--sandbox", relaxIsolation ? "workspace" : "strict");
        }
        // The option to disallow tools is ignored in interactive sessions, but deny rules always apply, also to subagents
        // Without a path pattern, the read rule would also block the search tool that is needed to find any MCP tools
        for (var tool : relaxIsolation ? List.of("Bash") : List.of("Bash", "Read(**)", "Edit", "Grep")) {
            command.add("--deny").addQuoted(tool);
        }
        // The memory search is not covered by the deny rules
        command.fixedEnvironment("GROK_MEMORY", relaxIsolation ? "1" : "0");
        if (relaxIsolation) {
            // Local file changes have to be confirmed, regardless of the user settings
            command.add("--permission-mode", "default");
        }
        if (webAccess) {
            // Only the web search is enabled by default
            command.fixedEnvironment("GROK_WEB_FETCH", "1");
        } else {
            // This also disables fetching web pages
            command.add("--disable-web-search");
        }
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
