package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@Builder
@Jacksonized
@JsonTypeName("codexCli")
public class CodexAgent extends McpCliAgent {

    private static final String SESSION_ENV_VAR = "XPIPE_MCP_SESSION";

    @Override
    public String getExecutable() {
        return "codex";
    }

    @Override
    public String getWebsite() {
        return "https://openai.com/codex/";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.CODEX);
    }

    @Override
    public boolean supportsLocalSandbox() {
        return true;
    }

    @Override
    protected boolean useUniqueMcpServerName() {
        // The -c overrides are merged into an existing server definition of the user configuration with the same name
        return true;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // Codex reads the AGENTS.md file of the working directory as project instructions
        host.writeFile(createSystemPrompt(configuration), "AGENTS.md");

        // Values that are not valid TOML are interpreted as plain strings, which avoids nested quoting.
        // The session header is passed via an environment variable for the same reason
        var server = "mcp_servers." + getMcpServerName(configuration);
        var command = CommandBuilder.of()
                .fixedEnvironment(SESSION_ENV_VAR, getApprovedSession(configuration))
                .add(getExecutable());
        if (configuration.getInitialPrompt() != null) {
            command.addLiteral(configuration.getInitialPrompt());
        }
        command.add("--sandbox", host.supportsLocalSandbox() ? "read-only" : "danger-full-access")
                .add("-c")
                .addQuoted("features.shell_tool=false")
                // Prevent reading local images, the only other built-in tool that reads local files
                .add("-c")
                .addQuoted("features.view_image=false");
        for (var feature : List.of(
                "computer_use", "browser_use", "browser_use_external", "in_app_browser", "in_app_local_automation")) {
            command.add("-c").addQuoted("features." + feature + "=false");
        }
        // The overrides below require Codex to run without its shared background server anyway.
        // Disabling the auto start suppresses the startup notice about it and, unlike --no-daemon, works with older versions
        command.add("-c")
                .addQuoted("features.daemon_auto_start=false")
                // The AGENTS.md file contains the MCP server instructions. With long system notes,
                // it can exceed the default limit of 32 KiB, beyond which it is silently cut off
                .add("-c")
                .addQuoted("project_doc_max_bytes=524288")
                .add("-c")
                .addQuoted(server + ".url=" + getMcpUrl())
                // Commands can run for an arbitrary amount of time and there is no value to disable the timeout
                .add("-c")
                .addQuoted(server + ".tool_timeout_sec=1e9")
                .add("-c")
                .addQuoted(server + ".env_http_headers." + AppMcpServer.APPROVED_SESSION_HEADER + "=" + SESSION_ENV_VAR)
                // Keep the terminal title set by XPipe
                .add("-c")
                .addQuoted("tui.terminal_title=[]");
        for (var tool : getAllowedTools(configuration)) {
            command.add("-c").addQuoted(server + ".tools." + tool + ".approval_mode=approve");
        }
        return command;
    }
}
