package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.JacksonMapper;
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
@JsonTypeName("qwenCode")
public class QwenAgent extends McpCliAgent {

    boolean relaxIsolation;
    boolean webAccess;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<QwenAgent> property) {
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        var webAccess = new SimpleBooleanProperty(property.getValue().isWebAccess());
        return new OptionsBuilder()
                .nameAndDescription("agentRelaxIsolation")
                .addToggle(relaxIsolation)
                .nameAndDescription("agentWebAccess")
                .addToggle(webAccess)
                .bind(
                        () -> QwenAgent.builder()
                                .relaxIsolation(relaxIsolation.get())
                                .webAccess(webAccess.get())
                                .build(),
                        property);
    }

    @Override
    public String getExecutable() {
        return "qwen";
    }

    @Override
    public String getWebsite() {
        return "https://qwenlm.github.io/qwen-code-docs";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.QWEN_CODE);
    }

    @Override
    public boolean supportsExclusiveMcpAccess() {
        return true;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // Qwen reads the QWEN.md file of the working directory as context
        host.writeFile(createSystemPrompt(configuration), "QWEN.md");

        // The terminal title can only be configured via settings
        host.writeFile(createProjectSettings(), ".qwen", "settings.json");
        var mcpConfig = host.writeFile(createMcpConfig(configuration), "mcp.json");

        // Servers passed via --mcp-config override any configured servers of the same name
        var command = CommandBuilder.of()
                // Tool calls are otherwise aborted after a few minutes without progress notifications
                .fixedEnvironment("QWEN_CODE_MCP_TOOL_IDLE_TIMEOUT_MS", "0")
                .add(getExecutable())
                .add("--mcp-config")
                .addFile(mcpConfig)
                // Only connect to the server for this session
                .add("--allowed-mcp-server-names")
                .addQuoted(getMcpServerName(configuration));
        if (relaxIsolation) {
            // Local file changes have to be confirmed, regardless of the user settings
            command.add("--approval-mode", "default");
        }
        // The local built-in tools would operate on the wrong system, so the agent has to use the MCP tools
        command.add("--exclude-tools")
                .add("run_shell_command", "notebook_edit", "monitor", "lsp", "glob", "grep_search", "list_directory")
                // Subagents can edit files without confirmation, or run other installed agents with their own tools
                .add("agent", "workflow");
        if (!relaxIsolation) {
            // Excluded tools are also not available for managing memories
            command.add("read_file", "write_file", "edit");
        }
        if (!webAccess) {
            command.add("web_fetch", "web_search");
        }
        command.add("--allowed-tools");
        for (var tool : getAllowedTools(configuration)) {
            command.addQuoted(getMcpToolPermissionName(configuration, tool));
        }
        // The array options above would consume a positional prompt, so pass it as an option
        if (configuration.getInitialPrompt() != null) {
            command.add("--prompt-interactive").addLiteral(configuration.getInitialPrompt());
        }
        return command;
    }

    private String createMcpConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        var server = root.putObject("mcpServers").putObject(getMcpServerName(configuration));
        server.put("httpUrl", getMcpUrl());
        // Commands can run for an arbitrary amount of time. Higher values would overflow the timer
        server.put("timeout", Integer.MAX_VALUE);
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, getApprovedSession(configuration));
        return mapper.writeValueAsString(root);
    }

    private String createProjectSettings() {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        // Keep the terminal title set by XPipe
        var ui = root.putObject("ui");
        ui.put("hideWindowTitle", true);
        ui.put("showStatusInTitle", false);
        if (relaxIsolation) {
            root.putObject("memory").put("enableManagedAutoMemory", true);
        }
        return mapper.writeValueAsString(root);
    }
}
