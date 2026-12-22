package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.fs.ShellFileSystem;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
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
import java.util.Locale;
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
    boolean relaxIsolation;
    boolean webAccess;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<HermesAgent> property) {
        var profile = new SimpleStringProperty(property.getValue().getProfile());
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        var webAccess = new SimpleBooleanProperty(property.getValue().isWebAccess());

        return new OptionsBuilder()
                .nameAndDescription("hermesProfile")
                .documentationLink("https://hermesagent.com/docs/user-guide/profiles")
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
                        () -> HermesAgent.builder()
                                .profile(profile.get())
                                .relaxIsolation(relaxIsolation.get())
                                .webAccess(webAccess.get())
                                .build(),
                        property);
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
                // Only the MCP toolset and optionally memories, skills, and web access, none of the other built-in tools
                .add("-t")
                .addQuoted("mcp-" + getMcpServerName(configuration)
                        + (relaxIsolation ? ",memory,skills" : "")
                        + (webAccess ? ",web" : ""))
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

        if (relaxIsolation) {
            // With this enabled, the agent could run local commands by creating and viewing a skill
            setProfileConfig(sc, profile, "skills.inline_shell", "false");
            linkMemoryDirectories(sc, profile);
        }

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

    // The memories and skills of a clone are copies that are lost on deletion, so use the ones of the source profile
    // directly. Hermes locks and reloads the files for each change, so multiple sessions can share them
    private void linkMemoryDirectories(ShellControl sc, String profile) throws Exception {
        var sourceProfile = getSourceProfileDirectory(sc);
        var targetProfile = getHermesHome(sc).join("profiles", profile);

        // Hermes installs its bundled skills on launch, and clones don't keep the opt-out of the source profile
        var skillsOptOut = ".no-bundled-skills";
        if (sc.view().fileExists(sourceProfile.join(skillsOptOut))) {
            sc.view().touch(targetProfile.join(skillsOptOut));
        }

        for (var name : List.of("memories", "skills")) {
            var source = sourceProfile.join(name);
            var link = targetProfile.join(name);
            sc.view().mkdir(source);
            sc.view().deleteDirectory(link);
            // In contrast to symbolic links, junctions don't require elevation on Windows
            if (sc.getShellDialect() == ShellDialects.CMD) {
                sc.command(CommandBuilder.of()
                                .add("mklink", "/J")
                                .addFile(link.toWindows())
                                .addFile(source.toWindows()))
                        .execute();
            } else if (ShellDialects.isPowershell(sc)) {
                sc.command(CommandBuilder.of()
                                .add("New-Item", "-ItemType", "Junction", "-Path")
                                .addCmdletFile(link.toWindows())
                                .add("-Target")
                                .addCmdletFile(source.toWindows()))
                        .execute();
            } else {
                sc.getShellDialect()
                        .symbolicLink(sc, link.toString(), source.toString())
                        .execute();
            }
        }
    }

    private FilePath getSourceProfileDirectory(ShellControl sc) throws Exception {
        var home = getHermesHome(sc);
        var name = profile != null ? profile.strip() : "";
        if (name.isEmpty()) {
            var activeFile = home.join("active_profile");
            name = sc.view().fileExists(activeFile)
                    ? sc.view().readTextFile(activeFile).strip()
                    : "";
        }

        // The default profile is the home directory itself, all others are stored in lowercase
        name = name.toLowerCase(Locale.ROOT);
        return name.isEmpty() || name.equals("default") ? home : home.join("profiles", name);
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
                if (ShellDialects.isPowershell(sc)) {
                    // Older PowerShell versions also delete the contents of linked directories.
                    // This only removes links or empty directories
                    for (var link : List.of("memories", "skills")) {
                        var arg = sc.getShellDialect()
                                .cmdletFileArgument(dir.join(link).toString());
                        sc.command("[System.IO.Directory]::Delete(" + arg + ")").executeAndCheck();
                    }
                }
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
