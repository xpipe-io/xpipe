package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;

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
@JsonTypeName("codexCli")
public class CodexAgent extends McpCliAgent {

    private static final String SESSION_ENV_VAR = "XPIPE_MCP_SESSION";

    String profile;
    boolean relaxIsolation;
    boolean webAccess;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<CodexAgent> property) {
        var profile = new SimpleStringProperty(property.getValue().getProfile());
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        var webAccess = new SimpleBooleanProperty(property.getValue().isWebAccess());

        return new OptionsBuilder()
                .nameAndDescription("codexProfile")
                .documentationLink("https://developers.openai.com/codex/config-advanced#profiles")
                .addComp(
                        new TextFieldComp(profile)
                                .apply(struc -> struc.setPromptText("sysadmin"))
                                .maxWidth(600),
                        profile)
                .nameAndDescription("agentRelaxIsolation")
                .addToggle(relaxIsolation)
                .nameAndDescription("agentWebAccess")
                .addToggle(webAccess)
                .bind(
                        () -> CodexAgent.builder()
                                .profile(profile.get())
                                .relaxIsolation(relaxIsolation.get())
                                .webAccess(webAccess.get())
                                .build(),
                        property);
    }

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
        if (profile != null && !profile.isBlank()) {
            checkProfile(host.getShellControl(), profile.strip());
            command.add("--profile").addLiteral(profile.strip());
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
        // The default only uses a cached index without accessing any pages
        command.add("-c").addQuoted("web_search=" + (webAccess ? "live" : "disabled"));
        if (relaxIsolation) {
            // Memories are otherwise read with the shell tool, and sessions with MCP tool calls can be excluded from them
            for (var setting : List.of(
                    "features.memories=true",
                    "memories.dedicated_tools=true",
                    "memories.disable_on_external_context=false")) {
                command.add("-c").addQuoted(setting);
            }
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

    // Codex silently uses the base configuration if the profile file does not exist
    private void checkProfile(ShellControl sc, String name) throws Exception {
        var env = sc.view().getEnvironmentVariable("CODEX_HOME");
        var home = env.isPresent() && !env.get().isBlank()
                ? FilePath.of(env.get())
                : sc.view().userHome().join(".codex");
        var file = home.join(name + ".config.toml");
        if (!sc.view().fileExists(file)) {
            throw ErrorEventFactory.expected(new IllegalArgumentException(
                    "Codex profile " + name + " does not exist. Expected a profile file at " + file));
        }
    }
}
