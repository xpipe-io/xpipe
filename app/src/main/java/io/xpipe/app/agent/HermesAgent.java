package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.fs.ShellFileSystem;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleStringProperty;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Value
@EqualsAndHashCode(callSuper = false)
@Builder
@Jacksonized
@JsonTypeName("hermesAgent")
public class HermesAgent extends McpCliAgent {

    private static final Map<UUID, String> ACTIVE_PROFILES = new ConcurrentHashMap<>();

    String profile;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<HermesAgent> property) {
        var profile = new SimpleStringProperty(property.getValue().getProfile());

        return new OptionsBuilder()
                .nameAndDescription("hermesProfile")
                .documentationLink("https://hermesagent.com/docs/user-guide/profiles")
                .addComp(
                        new TextFieldComp(profile)
                                .apply(struc -> struc.setPromptText("sysadmin"))
                                .maxWidth(600),
                        profile)
                .bind(() -> HermesAgent.builder().profile(profile.get()).build(), property);
    }

    @Override
    public String getExecutable() {
        return "hermes";
    }

    @Override
    public String getWebsite() {
        return "https://hermes-agent.nousresearch.com";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.HERMES);
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // Hermes reads the AGENTS.md file of the working directory as context
        host.writeFile(createSystemPrompt(configuration), "AGENTS.md");

        ThreadHelper.runAsync(() -> deleteStaleProfiles(host));
        var profile = createProfile(configuration);

        var command = CommandBuilder.of()
                .add(getExecutable(), "-p", profile, "chat")
                .add("--source", "tool")
                // Native mode is the only way to hide the banner
                .add("--native")
                // Only the MCP toolset, none of the built-in local tools
                .add("-t")
                .addQuoted("mcp-" + getMcpServerName(configuration))
                // The gateway only connects MCP servers of new profiles in its periodic housekeeping.
                // This takes the place of an initial prompt, as only one can be passed
                .add("-q")
                .addQuoted("/reload-mcp");
        return command;
    }

    @Override
    public boolean supportsInitialPromptTools() {
        return false;
    }

    @Override
    protected void onSessionClosed(AgentLaunchConfig configuration) {
        // The gateway would otherwise keep reconnecting to the MCP server with the revoked session
        var profile = ACTIVE_PROFILES.remove(configuration.getMcpSession());
        if (profile != null) {
            ThreadHelper.runAsync(() -> deleteProfile(configuration.getHost(), profile));
        }
    }

    private String createProfile(AgentLaunchConfig configuration) throws Exception {
        // MCP servers can only be configured per profile, a clone keeps the credentials and model settings
        var profile = getProfilePrefix() + UUID.randomUUID().toString().substring(0, 8);
        var sc = configuration.getHost().getShellControl();
        // Registered first, as the cleanup of stale profiles runs at the same time and would delete it otherwise
        ACTIVE_PROFILES.put(configuration.getMcpSession(), profile);
        var create = CommandBuilder.of().add(getExecutable(), "profile", "create", profile, "--clone", "--no-alias");
        // Hermes clones its active profile by default
        if (this.profile != null && !this.profile.isBlank()) {
            create.add("--clone-from").addLiteral(this.profile.strip());
        }
        sc.command(create)
                .withExceptionConverter(e -> ErrorEventFactory.expectedIfContains(
                        e, "Source profile", "Invalid profile name", "is not a valid profile name"))
                .execute();

        // Passing the session as an argument would make it visible in the process list,
        // so it is written to the profile environment and referenced from the configuration
        var envFile = getHermesHome(sc).join("profiles", profile, ".env");
        var env = sc.view().fileExists(envFile) ? sc.view().readTextFile(envFile).stripTrailing() : "";
        sc.view()
                .writeTextFile(
                        envFile,
                        (env.isEmpty() ? "" : env + "\n") + "XPIPE_MCP_SESSION=" + getApprovedSession(configuration)
                                + "\n");

        // Commands can run for an arbitrary amount of time and there is no value to disable the timeout
        var servers = "{%s: {url: %s, timeout: 31536000, headers: {%s: '${XPIPE_MCP_SESSION}'}}}"
                .formatted(getMcpServerName(configuration), getMcpUrl(), AppMcpServer.APPROVED_SESSION_HEADER);
        // Replacing the section of a cloned profile that already has MCP servers is refused without the force flag,
        // which older versions don't have
        var replaced = sc.command(CommandBuilder.of()
                        .add(getExecutable(), "-p", profile, "config", "set", "mcp_servers")
                        .addLiteral(servers))
                .executeAndCheck();
        if (!replaced) {
            sc.command(CommandBuilder.of()
                            .add(getExecutable(), "-p", profile, "config", "set", "--force", "mcp_servers")
                            .addLiteral(servers))
                    .execute();
        }
        // The reload is started automatically on launch and would otherwise ask for confirmation
        setProfileConfig(sc, profile, "approvals.mcp_reload_confirm", "false");
        // The AGENTS.md file contains the MCP server instructions. For models with small context windows, context
        // files are cut in the middle after 20,000 characters. This is the upper limit that Hermes uses otherwise
        setProfileConfig(sc, profile, "context_file_max_chars", "500000");
        // The general tool deadlines also apply to MCP tools, a value of 0 disables them
        setProfileConfig(sc, profile, "timeouts.tools.sequential_call", "0");
        setProfileConfig(sc, profile, "timeouts.tools.concurrent_batch", "0");
        return profile;
    }

    private void setProfileConfig(ShellControl sc, String profile, String key, String value) throws Exception {
        sc.command(CommandBuilder.of()
                        .add(getExecutable(), "-p", profile, "config", "set", key)
                        .addLiteral(value))
                .execute();
    }

    private void deleteStaleProfiles(AgentHost host) {
        try {
            var sc = host.getShellControl();
            var profiles = getHermesHome(sc).join("profiles");
            if (!sc.view().directoryExists(profiles)) {
                return;
            }

            var fs = new ShellFileSystem(sc);
            // Only match the exact format, as the prefix of one edition is also a prefix of the other one's
            var pattern = Pattern.compile(Pattern.quote(getProfilePrefix()) + "[0-9a-f]{8}");
            List<String> stale;
            try (var list = fs.listFiles(fs, profiles)) {
                stale = list.map(e -> e.getPath().getFileName())
                        .filter(name -> pattern.matcher(name).matches() && !ACTIVE_PROFILES.containsValue(name))
                        .toList();
            }
            stale.forEach(name -> deleteProfile(host, name));
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable("Hermes profile cleanup failed", e).omit().handle();
        }
    }

    private void deleteProfile(AgentHost host, String name) {
        try {
            var sc = host.getShellControl();
            var profiles = getHermesHome(sc).join("profiles");
            var tombstone = profiles.join(".deleted", name);
            if (!sc.view().fileExists(tombstone)) {
                // Hermes also has to detach the profile from its running gateway
                sc.command(CommandBuilder.of().add(getExecutable(), "profile", "delete", name, "--yes"))
                        .executeAndCheck();
            }

            // The gateway keeps files of deleted profiles open until it exits, so the directory might remain
            var dir = profiles.join(name);
            if (sc.view().fileExists(tombstone) && sc.view().directoryExists(dir)) {
                sc.getShellDialect().deleteFileOrDirectory(sc, dir.toString()).executeAndCheck();
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable("Hermes profile cleanup failed", e).omit().handle();
        }
    }

    private String getProfilePrefix() {
        // Different editions running at the same time must not delete each other's profiles
        return AppNames.ofCurrent().getKebapName() + "-";
    }

    private FilePath getHermesHome(ShellControl sc) throws Exception {
        var env = sc.view().getEnvironmentVariable("HERMES_HOME");
        if (env.isPresent() && !env.get().isBlank()) {
            return FilePath.of(env.get());
        }

        if (sc.getOsType() == OsType.WINDOWS) {
            return sc.view().windowsLocalAppData().join("hermes");
        }
        return sc.view().userHome().join(".hermes");
    }
}
