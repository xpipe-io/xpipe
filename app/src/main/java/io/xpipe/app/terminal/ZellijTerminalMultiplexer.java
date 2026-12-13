package io.xpipe.app.terminal;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.*;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.HttpProxy;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.SneakyThrows;
import lombok.extern.jackson.Jacksonized;

import java.util.ArrayList;
import java.util.List;

@Builder
@Jacksonized
@JsonTypeName("zellij")
public class ZellijTerminalMultiplexer implements TerminalMultiplexer {

    @Override
    public boolean requiresUnixEnvironment() {
        return false;
    }

    @Override
    public boolean isSupported() throws Exception {
        if (OsType.ofLocal() == OsType.WINDOWS) {
            var p = TerminalProxyManager.getProxy();
            if (p.isPresent() && p.get().view().findProgram("zellij").isPresent()) {
                return true;
            }
        }
        return LocalShell.getShell().view().findProgram("zellij").isPresent();
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.ZELLIJ);
    }

    @Override
    public boolean supportsSplitView() {
        return true;
    }

    @Override
    public String getDocsLink() {
        return "https://zellij.dev/";
    }

    @Override
    public boolean shouldSelect() throws Exception {
        return LocalShell.getShell().view().findProgram("zellij").isPresent();
    }

    @Override
    public void checkSupported(ShellControl sc) throws Exception {
        ExecutableLookup.isInPathOrThrow(sc, "zellij");
    }

    private int getPauseMillis() {
        // zellij is prone to issues when running commands too fast after each other
        // WSL in PowerShell seems to respond slower
        return OsType.ofLocal() == OsType.WINDOWS && ShellDialects.isPowershell(LocalShell.getDialect())
                && TerminalProxyManager.getProxy().isPresent() ? 1500 : 500;
    }

    private String getPaneInput(ShellControl sc, String command) {
        return " " + command + sc.getShellDialect().getConcatenationOperator() + "exit";
    }

    private String getCwdArgument(ShellControl control) {
        return TerminalMultiplexer.getPaneDirectory(control)
                .map(dir -> " --cwd " + TerminalMultiplexer.literalArgument(control.getShellDialect(), dir))
                .orElse("");
    }

    private String getEnterCommand(ShellControl sc) {
        return "zellij -s xpipe action write " + (sc.getOsType() == OsType.WINDOWS ? "13" : "10");
    }

    private void createBackgroundSession(ShellControl sc) throws Exception {
        var command = CommandBuilder.of().add("zellij", "attach", "--create-background", "xpipe");
        if (sc.getOsType() != OsType.WINDOWS) {
            sc.command(command).executeAndCheck();
            return;
        }

        // Use the current shell to be able to write commands with the correct syntax into the panes
        command.fixedEnvironment("SHELL", sc.getShellDialect().getExecutableName() + ".exe");
        command.fixedEnvironment("TERM", "xterm-256color");
        command.fixedEnvironment("COLORTERM", "truecolor");
        command.fixedEnvironment(HttpProxy.getEnvironmentVariables());

        // The zellij server and its panes inherit and use our stdio on Windows,
        // so launch it from a hidden window that does not inherit any handles
        // The local powershell can be the parent of this shell, which would block while this shell is active
        var powershell = ShellDialects.isPowershell(sc)
                ? sc
                : LocalShell.getLocalPowershell()
                        .orElseThrow(() -> new IllegalStateException("Unable to start local powershell"));
        powershell.command(powershell.getShellDialect().launchAsync(command, false)).execute();

        // We need to wait for the start as we launched it async
        for (int i = 0; i < 100; i++) {
            var sessions = sc.command(CommandBuilder.of().add("zellij", "list-sessions", "--short", "--no-formatting"))
                    .readStdoutIfPossible();
            if (sessions.isPresent() && sessions.get().lines().anyMatch(s -> s.strip().equals("xpipe"))) {
                return;
            }
            ThreadHelper.sleep(100);
        }

        throw ErrorEventFactory.expected(
                new IllegalStateException("The zellij session xpipe did not start within 10 seconds"));
    }

    @Override
    public ShellScript launchForExistingSession(ShellControl control, TerminalLaunchConfiguration config)
            throws Exception {
        createBackgroundSession(control);

        var cwd = getCwdArgument(control);
        var l = new ArrayList<String>();
        var firstCommand =
                config.getPanes().getFirst().getDialectLaunchCommand().buildSimple();
        l.addAll(List.of(
                "zellij -s xpipe action new-tab" + cwd + " --name "
                        + TerminalMultiplexer.literalArgument(control.getShellDialect(), config.getColoredTitle()),
                "zellij -s xpipe action write-chars -- " + TerminalMultiplexer.literalArgument(control.getShellDialect(), getPaneInput(control, firstCommand)),
                "zellij -s xpipe action clear",
                getEnterCommand(control)));

        if (config.getPanes().size() > 1) {
            var splitIterator =
                    AppPrefs.get().terminalSplitStrategy().getValue().iterator();
            splitIterator.next();

            for (int i = 1; i < config.getPanes().size(); i++) {
                var iCommand =
                        config.getPanes().get(i).getDialectLaunchCommand().buildSimple();
                var direction = splitIterator.getSplitDirection();
                var directionString = direction == TerminalSplitStrategy.SplitDirection.HORIZONTAL
                        ? "--direction right"
                        : "--direction down";
                l.addAll(List.of(
                        "zellij -s xpipe action new-pane " + directionString
                                + cwd
                                + " --name "
                                + TerminalMultiplexer.literalArgument(control.getShellDialect(), config.getPanes().get(i).getTitle()),
                        "zellij -s xpipe action write-chars -- " + TerminalMultiplexer.literalArgument(control.getShellDialect(), getPaneInput(control, iCommand)),
                        "zellij -s xpipe action clear",
                        getEnterCommand(control),
                        "zellij -s xpipe action focus-next-pane"));
                splitIterator.next();
            }
        }

        return ShellScript.lines(l);
    }

    @Override
    public ShellScript launchNewSession(ShellControl control, TerminalLaunchConfiguration config) throws Exception {
        var configFile = getConfigFile(control);

        if (!control.view().fileExists(configFile)) {
            var def = control.command(CommandBuilder.of().add("zellij", "setup", "--dump-config"))
                    .readStdoutOrThrow();
            control.view().mkdir(configFile.getParent());
            control.view().writeTextFile(configFile, def);
        }

        var configText = control.view().readTextFile(configFile);
        var comment = "// show_startup_tips false";
        if (configText.contains(comment)) {
            var replaced = configText.replace(comment, "show_startup_tips false");
            control.view().writeTextFile(configFile, replaced);
        } else if (!configText.contains("show_startup_tips")) {
            control.view().writeTextFile(configFile, configText + "\n" + "show_startup_tips false");
        }

        var firstConfig = config.getPanes().getFirst();
        var firstCommand = firstConfig.getDialectLaunchCommand().buildSimple();

        // Set proper env variables for a terminal
        try (var sub = control.identicalDialectSubShell().start()) {
            sub.writeLine(sub.getShellDialect().prepareTerminalEnvironmentCommands(true));

            var countDown = CountDown.of().start(5000);
            var deleteCommand = sub.command("zellij delete-session -f xpipe");
            deleteCommand.killOnTimeout(countDown);
            // This way it doesn't throw an exception on timeout
            deleteCommand.readStdoutAndStderr();
            if (deleteCommand.getExitCode() == CommandControl.EXIT_TIMEOUT_EXIT_CODE) {
                sub.kill();
                control.start();
                sub.start();
                sub.writeLine(sub.getShellDialect().prepareTerminalEnvironmentCommands(true));
                var kill = sub.getOsType() == OsType.WINDOWS
                        ? CommandBuilder.of().add("taskkill", "/F", "/IM", "zellij.exe")
                        : CommandBuilder.of().add("killall", "zellij");
                sub.command(kill).executeAndCheck();
                sub.command("zellij delete-session -f xpipe").execute();
            }

            createBackgroundSession(sub);
        }

        // Pause before each batch in Java, as there is no sleep command that works in all dialects
        var pause = getPauseMillis();
        var cwd = getCwdArgument(control);
        var batches = new ArrayList<List<String>>();
        batches.add(List.of("zellij -s xpipe action new-tab" + cwd + " --name "
                + TerminalMultiplexer.literalArgument(control.getShellDialect(), config.getColoredTitle())));
        batches.add(List.of("zellij -s xpipe action go-to-tab 2"));
        var asyncLines = new ArrayList<String>();
        batches.add(asyncLines);
        asyncLines.addAll(List.of(
                "zellij -s xpipe action write-chars -- " + TerminalMultiplexer.literalArgument(control.getShellDialect(), getPaneInput(control, firstCommand)),
                "zellij -s xpipe action clear",
                getEnterCommand(control),
                "zellij -s xpipe action go-to-tab 1",
                "zellij -s xpipe action close-tab"));

        if (config.getPanes().size() > 1) {
            var splitIterator =
                    AppPrefs.get().terminalSplitStrategy().getValue().iterator();
            splitIterator.next();
            for (int i = 1; i < config.getPanes().size(); i++) {
                var iCommand =
                        config.getPanes().get(i).getDialectLaunchCommand().buildSimple();
                var direction = splitIterator.getSplitDirection();
                var directionString = direction == TerminalSplitStrategy.SplitDirection.HORIZONTAL
                        ? "--direction right"
                        : "--direction down";
                asyncLines.addAll(List.of(
                        "zellij -s xpipe action new-pane " + directionString + cwd + " --name "
                                + TerminalMultiplexer.literalArgument(control.getShellDialect(), config.getPanes().get(i).getTitle()),
                        "zellij -s xpipe action write-chars -- " + TerminalMultiplexer.literalArgument(control.getShellDialect(), getPaneInput(control, iCommand)),
                        "zellij -s xpipe action clear",
                        getEnterCommand(control),
                        "zellij -s xpipe action focus-next-pane"));
                splitIterator.next();
            }
        }

        var listener = new TerminalView.Listener() {
            @Override
            @SneakyThrows
            public void onSessionOpened(TerminalView.ShellSession session) {
                TerminalView.get().removeListener(this);

                // We might have changed the prefs meanwhile
                var isActive = TerminalMultiplexerManager.getEffectiveMultiplexer()
                        .map(terminalMultiplexer -> terminalMultiplexer == ZellijTerminalMultiplexer.this)
                        .orElse(false);
                if (!isActive) {
                    return;
                }

                ThreadHelper.runFailableAsync(() -> {
                    // Zellij sometimes freezes
                    var countDown = CountDown.of().start(10_000 + batches.size() * pause);
                    for (var batch : batches) {
                        ThreadHelper.sleep(pause);
                        var command = control.command(String.join("\n", batch));
                        command.killOnTimeout(countDown);
                        command.executeAndCheck();
                    }
                });
            }
        };
        TerminalView.get().addListener(listener);

        var l = new ArrayList<String>();
        l.add("zellij attach xpipe");
        return ShellScript.lines(l);
    }

    private FilePath getConfigFile(ShellControl sc) throws Exception {
        if (sc.getOsType() == OsType.MACOS) {
            return sc.view()
                    .userHome()
                    .join("Library", "Application Support", "org.Zellij-Contributors.Zellij", "config.kdl");
        } else if (sc.getOsType() == OsType.WINDOWS) {
            return sc.view().userHome().join(".config", "zellij", "config.kdl");
        } else {
            return sc.view()
                    .getEnvironmentVariable("XDG_CONFIG_HOME")
                    .filter(s -> !s.isBlank())
                    .map(FilePath::of)
                    .orElse(sc.view().userHome().join(".config"))
                    .join("zellij", "config.kdl");
        }
    }
}
