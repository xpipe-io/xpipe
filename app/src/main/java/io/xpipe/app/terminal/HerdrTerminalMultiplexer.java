package io.xpipe.app.terminal;

import io.xpipe.app.agent.*;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.PrefsCapabilities;
import io.xpipe.app.prefs.PrefsCapability;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.util.HttpProxy;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Builder
@Jacksonized
@JsonTypeName("herdr")
public class HerdrTerminalMultiplexer implements TerminalMultiplexer {

    private static final Set<String> checkedIntegrations = ConcurrentHashMap.newKeySet();
    private static final int MAX_AGENT_NAME_LENGTH = 32;

    private static String getIntegrationName(ExternalAgent agent) {
        if (agent instanceof ClaudeCodeAgent) {
            return "claude";
        }
        if (agent instanceof CodexAgent) {
            return "codex";
        }
        if (agent instanceof OpenCodeAgent) {
            return "opencode";
        }
        if (agent instanceof QwenAgent) {
            return "qwen";
        }
        if (agent instanceof GrokAgent) {
            return "grok";
        }
        if (agent instanceof PiAgent) {
            return "pi";
        }
        return null;
    }

    private static boolean isAgentLaunch(TerminalLaunchConfiguration config) {
        return config.getPanes().stream().anyMatch(pane -> AgentSessionTracker.isTracked(pane.getRequest()));
    }

    private static String getTabTitle(TerminalLaunchConfiguration config) {
        var title = config.getColoredTitle();
        var agent = AppPrefs.get().agent().getValue();
        if (!isAgentLaunch(config) || agent == null || getIntegrationName(agent) == null) {
            return title;
        }

        // herdr already shows recognized agents in the sidebar, so the agent name is redundant
        var suffix = " - " + agent.getDisplayName().getValue();
        return title.endsWith(suffix) ? title.substring(0, title.length() - suffix.length()) : title;
    }

    private static boolean runsOnAgentHost(ShellControl control) {
        var agentHost = AgentProxyManager.isProxyConfigured() ? AppPrefs.get().agentProxy().getValue() : null;
        var multiplexerHost = control.isLocal() ? null : AppPrefs.get().terminalProxy().getValue();
        return Objects.equals(agentHost, multiplexerHost);
    }

    private static void ensureAgentIntegration(ShellControl control, TerminalLaunchConfiguration config) {
        // The integration is installed into the agent configuration, which only exists where the agent runs
        if (!isAgentLaunch(config) || !runsOnAgentHost(control)) {
            return;
        }

        var agent = AppPrefs.get().agent().getValue();
        var name = agent != null ? getIntegrationName(agent) : null;
        // Only check once per session, the integration doesn't uninstall itself
        if (name == null || !checkedIntegrations.add(name)) {
            return;
        }

        try {
            var status = control.command(CommandBuilder.of().add("herdr", "integration", "status"))
                    .readStdoutOrThrow();
            // Lines are in the format <name>: <state> (<path>)
            var line = status.lines()
                    .map(String::strip)
                    .filter(s -> s.startsWith(name + ":"))
                    .findFirst();
            if (line.isEmpty()) {
                return;
            }

            var state = line.get().substring(name.length() + 1).strip();
            if (!state.startsWith("not installed") && !state.startsWith("outdated")) {
                return;
            }

            control.command(CommandBuilder.of().add("herdr", "integration", "install", name))
                    .execute();
        } catch (Exception ex) {
            checkedIntegrations.remove(name);
            ErrorEventFactory.fromThrowable(ex).handle();
        }
    }

    private static CommandBuilder commandBase() {
        return CommandBuilder.of().add("herdr", "--session", "xpipe");
    }

    private static CommandBuilder.Element argument(String s) {
        return sc -> TerminalMultiplexer.literalArgument(sc.getShellDialect(), s);
    }

    private static CommandBuilder runCommand(ShellControl sc, String paneId, String command) {
        // herdr ignores SHELL on Windows and always starts panes with pwsh.exe or powershell.exe
        var dialect = sc.getOsType() == OsType.WINDOWS ? ShellDialects.POWERSHELL : sc.getShellDialect();
        var clear = dialect.clearDisplayCommand();
        var op = dialect.getConcatenationOperator();
        return commandBase().add("pane", "run").add(argument(paneId)).add(argument(" " + clear + op + command + op + "exit"));
    }

    private static void waitForShell(ShellControl control, String paneId) throws Exception {
        // Input sent while the shell is still starting up can get mangled, e.g. by fish's terminal capability queries
        // Once the shell printed something, it is ready to read input
        control.command(commandBase().add("pane", "wait-output").add(argument(paneId))
                        .add("--regex").add(argument("\\S"))
                        .add("--source", "visible", "--timeout", "10000"))
                .executeAndCheck();
    }

    private static CommandBuilder withPaneDirectory(CommandBuilder command, ShellControl control) {
        TerminalMultiplexer.getPaneDirectory(control)
                .ifPresent(dir -> command.add("--cwd").add(argument(dir)));
        return command;
    }

    @Override
    public PrefsCapabilities getCapabilities() {
        var caps = TerminalMultiplexer.super.getCapabilities();
        var agent = PrefsCapability.of("terminalMultiplexerCapabilityAgentIntegration", PrefsCapability.Type.SUPPORTED);
        return PrefsCapabilities.of(agent).append(caps);
    }

    @Override
    public boolean requiresUnixEnvironment() {
        return false;
    }

    @Override
    public boolean isSupported() throws Exception {
        if (OsType.ofLocal() == OsType.WINDOWS) {
            var p = TerminalProxyManager.getProxy();
            if (p.isPresent() && p.get().view().findProgram("herdr").isPresent()) {
                return true;
            }
        }
        return LocalShell.getShell().view().findProgram("herdr").isPresent();
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.HERDR);
    }

    @Override
    public boolean supportsSplitView() {
        return true;
    }

    @Override
    public String getDocsLink() {
        return "https://herdr.dev/docs/cli-reference/";
    }

    @Override
    public boolean shouldSelect() throws Exception {
        return LocalShell.getShell().view().findProgram("herdr").isPresent();
    }

    @Override
    public void checkSupported(ShellControl sc) throws Exception {
        ExecutableLookup.isInPathOrThrow(sc, "herdr");
    }

    @Override
    public ShellScript launchForExistingSession(ShellControl control, TerminalLaunchConfiguration config) throws Exception {
        ensureAgentIntegration(control, config);
        var paneId = readPaneId(control, withPaneDirectory(commandBase().add("tab", "create", "--label").add(argument(getTabTitle(config))).add("--focus"), control),
                "root_pane");
        return ShellScript.lines(createPanes(control, config, paneId));
    }

    @Override
    public ShellScript launchNewSession(ShellControl control, TerminalLaunchConfiguration config) throws Exception {
        ensureAgentIntegration(control, config);
        if (control.command(CommandBuilder.of().add("herdr", "session", "stop", "xpipe")).executeAndCheck()) {
            // The stop can return while the old server is still exiting, which would then answer the status check below
            ThreadHelper.sleep(500);
        }
        // Don't restore the previous layout
        control.command(CommandBuilder.of().add("herdr", "session", "delete", "xpipe")).executeAndCheck();
        startServer(control);
        var started = false;
        for (int i = 0; i < 100; i++) {
            // The exit code is 0 even if the server is not running
            var status = control.command(commandBase().add("status", "server")).readStdoutIfPossible();
            if (status.isPresent() && status.get().contains("status: running")) {
                started = true;
                break;
            }
            ThreadHelper.sleep(100);
        }
        if (!started) {
            throw ErrorEventFactory.expected(
                    new IllegalStateException("The herdr server for session xpipe did not start within 10 seconds"));
        }

        var workspace = readResult(control, withPaneDirectory(commandBase().add("workspace", "create", "--label")
                .add(argument(AppNames.ofCurrent().getName()))
                .add("--focus"), control));
        control.command(commandBase().add("tab", "rename").add(argument(getId(workspace, "tab", "tab_id"))).add(argument(getTabTitle(config))))
                .execute();
        var paneId = getId(workspace, "root_pane", "pane_id");
        var l = createPanes(control, config, paneId);
        l.add(CommandBuilder.of().add("herdr", "session", "attach", "xpipe").buildFull(control));
        return ShellScript.lines(l);
    }

    private void startServer(ShellControl control) throws Exception {
        var sc = control.getOsType() == OsType.WINDOWS && !ShellDialects.isPowershell(control) ? LocalShell.getLocalPowershell().orElseThrow(
                () -> new IllegalStateException("Unable to start local powershell")) : control;
        var command = commandBase().add("server");
        command.fixedEnvironment("TERM", "xterm-256color");
        command.fixedEnvironment("COLORTERM", "truecolor");
        command.fixedEnvironment(HttpProxy.getEnvironmentVariables());
        sc.command(sc.getShellDialect().launchAsync(command, false)).execute();
    }

    private List<String> createPanes(ShellControl control, TerminalLaunchConfiguration config, String firstPaneId) throws Exception {
        var l = new ArrayList<String>();
        var firstCommand = config.getPanes().getFirst().getDialectLaunchCommand().buildSimple();
        waitForShell(control, firstPaneId);
        l.add(runCommand(control, firstPaneId, firstCommand).buildFull(control));
        nameAgentPane(control, config.getPanes().getFirst().getRequest(), firstPaneId);

        if (config.getPanes().size() > 1) {
            var splitIterator = AppPrefs.get().terminalSplitStrategy().getValue().iterator();
            var paneIds = new ArrayList<String>();
            paneIds.add(firstPaneId);
            for (int i = 1; i < config.getPanes().size(); i++) {
                var iCommand = config.getPanes().get(i).getDialectLaunchCommand().buildSimple();
                var direction = splitIterator.getSplitDirection();
                var directionString = direction == TerminalSplitStrategy.SplitDirection.HORIZONTAL ? "right" : "down";
                var targetPaneId = paneIds.get(splitIterator.getTargetPaneIndex());
                var paneId = readPaneId(control, withPaneDirectory(commandBase().add("pane", "split")
                        .add(argument(targetPaneId))
                        .add("--direction", directionString, "--ratio", "0.5", "--focus"), control), "pane");
                paneIds.add(paneId);
                control.command(commandBase().add("pane", "rename").add(argument(paneId)).add(argument(config.getPanes().get(i).getTitle())))
                        .execute();
                waitForShell(control, paneId);
                l.add(runCommand(control, paneId, iCommand).buildFull(control));
                nameAgentPane(control, config.getPanes().get(i).getRequest(), paneId);
                splitIterator.next();
            }
        }
        return l;
    }

    private void nameAgentPane(ShellControl control, UUID request, String paneId) {
        // herdr can only detect agents running on its own host
        var entries = AgentSessionTracker.getEntries(request);
        if (entries.isEmpty() || !runsOnAgentHost(control)) {
            return;
        }

        var name = createAgentName(
                entries.stream().map(DataStoreEntry::getName).collect(Collectors.joining("-")));
        ThreadHelper.runAsync(() -> {
            try {
                // The agent can only be renamed once herdr detected it in the pane,
                // which happens after the pane command ran and any tutorial was confirmed.
                // Detection is usually quick, confirming a tutorial can take a while
                var start = System.currentTimeMillis();
                while (AgentSessionTracker.isTracked(request)) {
                    // Failed checks are expected until detection and would spam the log
                    var detected = control.command(commandBase().add("agent", "get").add(argument(paneId)))
                            .sensitive()
                            .executeAndCheck();
                    if (detected) {
                        renameAgent(control, paneId, name);
                        return;
                    }

                    var elapsed = System.currentTimeMillis() - start;
                    if (elapsed >= 300_000) {
                        return;
                    }
                    ThreadHelper.sleep(elapsed < 30_000 ? 1000 : 10_000);
                }
            } catch (Exception ex) {
                ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
            }
        });
    }

    private void renameAgent(ShellControl control, String paneId, String name) throws Exception {
        // Names have to be unique among the live agents
        for (int i = 1; i <= 5; i++) {
            var suffix = i == 1 ? "" : "-" + i;
            var candidate = truncateAgentName(name, MAX_AGENT_NAME_LENGTH - suffix.length()) + suffix;
            var renamed = control.command(commandBase().add("agent", "rename").add(argument(paneId)).add(argument(candidate)))
                    .executeAndCheck();
            if (renamed) {
                return;
            }
        }
    }

    private static String createAgentName(String system) {
        // Names have to match [a-z][a-z0-9_-]{0,31}
        var name = system.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]+", "-")
                .replaceAll("^-+|-+$", "");
        if (name.isEmpty()) {
            name = "agent";
        } else if (!Character.isLetter(name.charAt(0))) {
            name = "agent-" + name;
        }
        return truncateAgentName(name, MAX_AGENT_NAME_LENGTH);
    }

    private static String truncateAgentName(String name, int length) {
        var truncated = name.length() > length ? name.substring(0, length) : name;
        return truncated.replaceAll("-+$", "");
    }

    private String readPaneId(ShellControl control, CommandBuilder command, String field) throws Exception {
        return getId(readResult(control, command), field, "pane_id");
    }

    private JsonNode readResult(ShellControl control, CommandBuilder command) throws Exception {
        var out = control.command(command).readStdoutOrThrow();
        return JacksonMapper.getDefault().readTree(out).path("result");
    }

    private String getId(JsonNode result, String field, String idField) {
        var id = result.path(field).path(idField);
        if (!id.isString() || id.stringValue().isBlank()) {
            throw new IllegalStateException("Unable to determine herdr " + idField + " from output: " + result);
        }
        return id.stringValue();
    }
}
