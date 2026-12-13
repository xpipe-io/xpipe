package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@Builder
@Jacksonized
@JsonTypeName("claudeCode")
public class ClaudeCodeAgent extends McpCliAgent {

    @Override
    public String getExecutable() {
        return "claude";
    }

    @Override
    public String getWebsite() {
        return "https://claude.com/product/claude-code";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.CLAUDE_CODE);
    }

    @Override
    public boolean supportsExclusiveMcpAccess() {
        return true;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        var mcpConfig = host.writeFile(createMcpConfig(configuration), "mcp.json");
        var systemPrompt = host.writeFile(createSystemPrompt(configuration), "system-prompt.md");

        // Keep the terminal title set by XPipe
        var command = CommandBuilder.of()
                .fixedEnvironment("CLAUDE_CODE_DISABLE_TERMINAL_TITLE", "1")
                .addFile(getExecutable());
        // The prompt has to come before the options as variadic options like --disallowedTools would consume it
        if (configuration.getInitialPrompt() != null) {
            command.addLiteral(configuration.getInitialPrompt());
        }
        command.add("--mcp-config")
                .addFile(mcpConfig)
                .add("--strict-mcp-config")
                .add("--restricted")
                .add("--append-system-prompt-file")
                .addFile(systemPrompt)
                // The local built-in tools would operate on the wrong system, so the agent has to use the MCP tools
                .add("--disallowedTools")
                .addQuoted("Bash,PowerShell,Read,Edit,Write,NotebookEdit,Glob,Grep")
                .add("--allowedTools")
                .addQuoted(String.join(
                        ",",
                        getAllowedTools(configuration).stream()
                                .map(tool -> getMcpToolPermissionName(configuration, tool))
                                .toList()));
        return command;
    }

    private String createMcpConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        var server = root.putObject("mcpServers").putObject(getMcpServerName(configuration));
        server.put("type", "http");
        server.put("url", getMcpUrl());
        // Commands can run for an arbitrary amount of time. Higher values are clamped to this limit
        server.put("timeout", Integer.MAX_VALUE);
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, getApprovedSession(configuration));
        return mapper.writeValueAsString(root);
    }
}
