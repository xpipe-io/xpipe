package io.xpipe.app.process;

import io.xpipe.app.fs.FileEntry;
import io.xpipe.app.fs.FileSystem;
import io.xpipe.app.terminal.TerminalExitBehavior;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.StreamCharset;

import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

public interface ShellDialect {

    String setEnvironmentVariableFromScriptCommand(String name, FilePath script);

    default boolean isMarkerDialect() {
        return false;
    }

    String unsetEnvironmentVariableCommand(String var);

    CommandBuilder launchAsync(CommandBuilder cmd, boolean window);

    default String getLicenseFeatureId() {
        return null;
    }

    String terminalLauncherScript(ShellControl sc, UUID request, String name, TerminalExitBehavior exitBehavior);

    String getExecutableName();

    default boolean isCompatibleTo(ShellDialect other) {
        return this.equals(other);
    }

    default boolean isSourceCompatibleTo(ShellDialect other) {
        return this.equals(other);
    }

    String getCatchAllVariable();

    String queryVersion(ShellControl shellControl) throws Exception;

    CommandControl queryFileSize(ShellControl shellControl, String file) throws Exception;

    long queryDirectorySize(ShellControl shellControl, String file) throws Exception;

    FilePath getInitFileName(ShellControl sc, int hash) throws Exception;

    CommandControl directoryExists(ShellControl shellControl, String directory);

    CommandControl evaluateExpression(ShellControl shellControl, String s);

    CommandControl resolvePath(ShellControl shellControl, String path);

    String literalArgument(String s);

    default String cmdletLiteralArgument(String s) {
        return literalArgument(s);
    }

    default String cmdletFileArgument(String s) {
        return fileArgument(s);
    }

    default String cmdletFileArgument(FilePath s) {
        return cmdletFileArgument(s.toString());
    }

    String prepareEnvironmentForCustomTerminalScripts();

    String fileArgument(String s);

    default String fileArgument(FilePath s) {
        return fileArgument(s.toString());
    }

    String quoteArgument(String s);

    default String cmdletQuoteArgument(String s) {
        return quoteArgument(s);
    }

    String prepareTerminalEnvironmentCommands(boolean local);

    String addToPathVariableCommand(List<String> entries, boolean append);

    String formatError(String err);

    default String applyInitFileCommand(ShellControl sc) throws Exception {
        return null;
    }

    String changeTitleCommand(String newTitle);

    CommandControl createStreamFileWriteCommand(ShellControl shellControl, String file, long totalBytes)
            throws Exception;

    default String getCdCommand(String directory) {
        return "cd \"" + directory + "\"";
    }

    String getScriptFileEnding();

    String assembleCommand(String command, Map<String, String> variables);

    Stream<FileEntry> listFiles(FileSystem fs, ShellControl control, String path, boolean sub) throws Exception;

    Stream<String> listRoots(ShellControl control) throws Exception;

    String getPauseCommand();

    String getWaitForEnterCommand();

    String prepareScriptContent(ShellControl sc, String content);

    default String prepareTerminalInitScriptContent(ShellControl sc, String content) {
        return prepareScriptContent(sc, content);
    }

    default String getPassthroughExitCommand() {
        return "exit";
    }

    default String getNormalExitCommand() {
        return "exit 0";
    }

    String environmentVariable(String name);

    default String getConcatenationOperator() {
        return ";";
    }

    String getDiscardStdoutOperator();

    String getDiscardAllOperator();

    String nullStdin(String command);

    ShellDialectAskpass getAskpass();

    String getSetEnvironmentVariableCommand(String variable, String value);

    default void setEnvironmentVariable(ShellControl sc, String variable, String value, boolean sensitive)
            throws Exception {
        var command = sc.command(getSetEnvironmentVariableCommand(variable, value));
        if (sensitive) {
            command.sensitive();
        }
        command.execute();
    }

    String getEchoCommand(String s, boolean toErrorStream);

    String getPrintVariableCommand(String name);

    CommandControl printUsernameCommand(ShellControl shellControl);

    String getPrintStartEchoCommand(String prefix);

    Optional<String> executeRobustBootstrapOutputCommand(ShellControl shellControl, String original) throws Exception;

    String getPrintExitCodeCommand(String id, String prefix, String suffix);

    int assignMissingExitCode();

    default String getPrintEnvironmentVariableCommand(String name) {
        return getPrintVariableCommand(name);
    }

    CommandBuilder getOpenScriptCommand(String file);

    String terminalInitCommand(ShellControl shellControl, String file, boolean exit);

    String runScriptCommand(ShellControl parent, String file);

    String runScriptInOtherDialectCommand(ShellControl parent, String file);

    String sourceScriptCommand(ShellControl sc, String file);

    String executeCommandWithShell(String cmd);

    CommandControl getMkdirsCommand(ShellControl sc, String dirs);

    CommandControl getFileReadCommand(ShellControl parent, String file);

    String getPrintWorkingDirectoryCommand();

    StreamCharset getTextCharset();

    default StreamCharset getScriptCharset() {
        return getTextCharset();
    }

    CommandControl getFileCopyCommand(ShellControl parent, String oldFile, String newFile);

    CommandControl getFileMoveCommand(ShellControl parent, String oldFile, String newFile);

    default boolean requiresScript(String content) {
        return content.contains("\n");
    }

    CommandControl createTextFileWriteCommand(ShellControl parent, String content, String file);

    CommandControl createScriptTextFileWriteCommand(ShellControl parent, String content, String file);

    CommandControl deleteFileOrDirectory(ShellControl sc, String file);

    String clearDisplayCommand();

    ShellLaunchCommand getLaunchCommand();

    ShellDumbMode getDumbMode();

    CommandControl createFileExistsCommand(ShellControl sc, String file) throws Exception;

    CommandControl symbolicLink(ShellControl sc, String linkFile, String targetFile);

    CommandControl getFileDeleteCommand(ShellControl parent, String file);

    CommandControl getFileTouchCommand(ShellControl parent, String file);

    String whichCommand(ShellControl sc, String executable) throws Exception;

    Charset determineCharset(ShellControl control) throws Exception;

    NewLine getNewLine();

    String getId();

    String getDisplayName();

    boolean doesEchoInputByDefault();
}
