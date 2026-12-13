package io.xpipe.app.terminal;

import io.xpipe.app.core.AppInstallation;
import io.xpipe.app.core.AppLogs;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.*;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.LocalExec;
import io.xpipe.app.util.OsType;

import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.Value;
import lombok.experimental.NonFinal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.stream.Collectors;

@Value
@RequiredArgsConstructor
@AllArgsConstructor
public class TerminalPaneConfiguration {

    private static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneId.systemDefault());

    UUID request;
    String title;
    int paneIndex;
    String scriptContent;
    ShellDialect scriptDialect;

    @NonFinal
    FilePath scriptFile = null;

    private static Path getLogFile(int index, DataStoreEntry entry) throws Exception {
        var logDir = AppProperties.get().getDataDir().resolve("sessions");
        Files.createDirectories(logDir);
        var suffix = index > 0 ? "-" + (index + 1) : "";
        var name = DataStorage.get().getStoreEntryDisplayName(entry) + "_" + DATE_FORMATTER.format(Instant.now())
                + suffix + ".log";
        // The file name is used in the logging shell scripts, so only keep basic chars
        var logName = OsFileSystem.ofLocal()
                .makeFileSystemCompatible(FilePath.of(name))
                .toString()
                .replaceAll("[^\\p{L}\\p{N}._\\-]", "_");
        return logDir.resolve(logName);
    }

    private static String getEnvOptionsResetCommand(ShellDialect dialect) {
        return LocalExec.getEnvironmentVariablesToReset().stream()
                .map(dialect::unsetEnvironmentVariableCommand)
                .collect(Collectors.joining("\n"));
    }

    public static TerminalPaneConfiguration create(
            UUID request,
            DataStoreEntry entry,
            String title,
            int paneIndex,
            boolean enableLogging,
            boolean clearScreen,
            TerminalExitBehavior exitBehavior)
            throws Exception {
        var debugMode = !AppProperties.get().isDevelopmentEnvironment() &&
                AppProperties.get().isDeveloperMode() &&
                AppLogs.get().isWriteToSysout();

        if (!enableLogging || !AppPrefs.get().enableTerminalLogging().get()) {
            var sc = LocalShell.getShell();
            var register = TerminalLauncher.getTerminalRegisterCommand(request, sc);
            var launcherScript = getEnvOptionsResetCommand(sc.getShellDialect()) + "\n" +
                    (debugMode ? sc.getShellDialect().getSetEnvironmentVariableCommand("XPIPE_DEBUG", "true") + "\n" : "") +
                    register + "\n" + sc.getShellDialect().terminalLauncherScript(sc, request, title, exitBehavior);
            var config = new TerminalPaneConfiguration(request, title, paneIndex, launcherScript, sc.getShellDialect());
            return config;
        }

        var log = getLogFile(paneIndex, entry);
        var sc = TerminalProxyManager.getProxy().orElse(LocalShell.getShell()).start();
        var logFile = sc.getLocalSystemAccess().translateFromLocalSystemPath(FilePath.of(log));

        if (sc.getOsType() == OsType.WINDOWS) {
            if (LocalShell.getLocalPowershell().isEmpty()) {
                throw ErrorEventFactory.expected(new IllegalStateException(
                        "PowerShell is required for terminal logging but it failed to start"));
            }

            var launcherScript = ScriptHelper.createExecScript(
                    ShellDialects.POWERSHELL,
                    sc,
                    ShellDialects.POWERSHELL.terminalLauncherScript(sc, request, title, exitBehavior));
            var content = """
                          %s
                          %s
                          %s
                          %s
                          echo 'Session logging is active, output file is "sessions\\%s"'
                          Start-Transcript -Force -LiteralPath "%s" | Out-Null
                          & "%s"
                          Stop-Transcript | Out-Null
                          echo 'Session logging is finished, output file is "sessions\\%s"'
                          """.formatted(
                            getEnvOptionsResetCommand(ShellDialects.POWERSHELL),
                            debugMode ? ShellDialects.POWERSHELL.getSetEnvironmentVariableCommand("XPIPE_DEBUG", "true") : "",
                            TerminalLauncher.getTerminalRegisterCommand(
                                    request, LocalShell.getLocalPowershell().orElseThrow()),
                            clearScreen ? ShellDialects.POWERSHELL.clearDisplayCommand() : "",
                            logFile.getFileName(),
                            logFile,
                            launcherScript,
                            logFile.getFileName());
            var config = new TerminalPaneConfiguration(request, title, paneIndex, content, ShellDialects.POWERSHELL);
            return config;
        } else {
            var found = sc.view().findProgram("script").isPresent();
            if (!found) {
                var suffix = sc.getOsType() == OsType.MACOS
                        ? "This command is available in the util-linux package which can be installed via homebrew."
                        : "This command is available in the util-linux package.";
                throw ErrorEventFactory.expected(
                        new IllegalStateException("Logging requires the script command to be installed. " + suffix));
            }

            // The launcher script always runs in the local shell, even when it is started from within a proxy
            var launcherContent = LocalShell.getShell()
                    .getShellDialect()
                    .terminalLauncherScript(LocalShell.getShell(), request, title, exitBehavior);
            if (sc != LocalShell.getShell()) {
                // Environment variables of the proxy shell are not passed on to the local shell
                launcherContent = getEnvOptionsResetCommand(LocalShell.getDialect()) + "\n"
                        + (debugMode
                                ? LocalShell.getDialect().getSetEnvironmentVariableCommand("XPIPE_DEBUG", "true") + "\n"
                                : "")
                        + launcherContent;
            }
            var launcherScript = ScriptHelper.createExecScript(LocalShell.getShell(), launcherContent);
            var command = sc == LocalShell.getShell()
                    ? launcherScript
                    : LocalShell.getShell()
                            .getShellDialect()
                            .getOpenScriptCommand(launcherScript.toString())
                            .buildFull(LocalShell.getShell());
            var cliExecutable = sc.getLocalSystemAccess()
                    .translateFromLocalSystemPath(
                            FilePath.of(AppInstallation.ofCurrent().getCliExecutablePath()));
            var scriptCommand = sc.getOsType() == OsType.MACOS || sc.getOsType() == OsType.BSD
                    ? "script -e -q '%s' \"%s\"".formatted(logFile, command)
                    : "script --quiet --command '%s' \"%s\"".formatted(command, logFile);
            var content = """
                          %s
                          %s
                          %s
                          %s
                          echo "Session logging is active, output file is sessions/%s"
                          %s
                          echo "Session logging is finished, output file is sessions/%s"
                          cat "%s" | "%s" terminal-clean > "%s.txt"
                          """.formatted(
                            getEnvOptionsResetCommand(sc.getShellDialect()),
                            debugMode ? sc.getShellDialect().getSetEnvironmentVariableCommand("XPIPE_DEBUG", "true") : "",
                            TerminalLauncher.getTerminalRegisterCommand(request, sc),
                            clearScreen ? sc.getShellDialect().clearDisplayCommand() : "",
                            logFile.getFileName(),
                            scriptCommand,
                            logFile.getFileName(),
                            logFile,
                            cliExecutable,
                            logFile.getBaseName());
            var config = new TerminalPaneConfiguration(request, title, paneIndex, content, sc.getShellDialect());
            config.scriptFile = ScriptHelper.createExecScript(sc.getShellDialect(), sc, content);
            return config;
        }
    }

    public TerminalPaneConfiguration withScript(ShellDialect d, String content) {
        return new TerminalPaneConfiguration(request, title, paneIndex, content, d);
    }

    @SneakyThrows
    public synchronized FilePath getScriptFile() {
        if (scriptFile == null) {
            scriptFile = ScriptHelper.createExecScript(scriptDialect, LocalShell.getShell(), scriptContent);
        }
        return scriptFile;
    }

    public synchronized CommandBuilder getDialectLaunchCommand() {
        var open = scriptDialect.getOpenScriptCommand(getScriptFile().toString());
        return open;
    }
}
