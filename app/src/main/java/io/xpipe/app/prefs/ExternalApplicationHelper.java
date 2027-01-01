package io.xpipe.app.prefs;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ExternalApplicationHelper {

    public static String replaceVariableArgument(String format, String variable, String value, boolean quoteLiteral) {
        var substitute = quoteLiteral ? LocalShell.getDialect().literalArgument(value) : value;
        // Also replaces existing quotes, as the shell would otherwise evaluate the value outside of them
        var name = Pattern.quote("$" + variable);
        // Legacy variables were not upper case
        return Pattern.compile("\"" + name + "\"|'" + name + "'|" + name, Pattern.CASE_INSENSITIVE)
                .matcher(format)
                .replaceAll(m -> {
                    // For cmd, single quotes inside of double quotes belong to the argument, e.g. a PowerShell command
                    var keepQuotes = m.group().startsWith("'")
                            && LocalShell.getDialect() == ShellDialects.CMD
                            && isInsideDoubleQuotes(format, m.start());
                    return Matcher.quoteReplacement(keepQuotes ? "'" + substitute + "'" : substitute);
                });
    }

    private static boolean isInsideDoubleQuotes(String s, int index) {
        return s.substring(0, index).chars().filter(c -> c == '"').count() % 2 == 1;
    }

    public static void startAsync(String raw) throws Exception {
        if (raw == null) {
            return;
        }

        raw = raw.strip();
        if (raw.isEmpty()) {
            return;
        }

        var exec = parseExecutable(raw);
        if (exec == null) {
            return;
        }

        var quoted = raw.startsWith("\"") || raw.startsWith("'");
        // Keep the original spacing, as it might be part of quoted arguments
        var args = raw.substring(exec.length() + (quoted ? 2 : 0)).strip();

        // Only cmd doesn't handle single quotes itself. PowerShell would evaluate expressions inside double quotes
        if (LocalShell.getDialect() == ShellDialects.CMD) {
            args = convertSingleQuotedArguments(args);
        }

        // Custom commands are not checked, as they can contain variables or omit the extension
        try (var sc = LocalShell.getShell().start()) {
            startAsync(sc, exec, CommandBuilder.of().addFile(exec).addIf(!args.isEmpty(), args));
        }
    }

    private static String parseExecutable(String raw) {
        // The executable can be quoted with either double or single quotes
        if (raw.startsWith("\"") || raw.startsWith("'")) {
            var end = raw.indexOf(raw.charAt(0), 1);
            return end != -1 ? raw.substring(1, end) : null;
        }

        return raw.split("\\s+")[0];
    }

    private static void checkExecutable(ShellControl sc, String exec) throws Exception {
        var execFile = FilePath.of(exec);
        if (execFile.isAbsolute()) {
            // Windows also starts programs without the extension
            var exists = sc.view().fileExists(execFile)
                    || (OsType.ofLocal() == OsType.WINDOWS && sc.view().fileExists(FilePath.of(exec + ".exe")));
            if (!exists) {
                throw ErrorEventFactory.expected(new IOException("Executable " + execFile + " does not exist"));
            }
        } else {
            ExecutableLookup.isInPathOrThrow(sc, exec);
        }
    }

    private static final Pattern SINGLE_QUOTED_ARGUMENT = Pattern.compile("'((?:[^']|'')*)'");

    private static String convertSingleQuotedArguments(String args) {
        return SINGLE_QUOTED_ARGUMENT
                .matcher(args)
                .replaceAll(m -> Matcher.quoteReplacement("\"" + m.group(1).replace("''", "'") + "\""));
    }

    public static void startAsync(CommandBuilder b) throws Exception {
        try (var sc = LocalShell.getShell().start()) {
            var base = b.buildBaseParts(sc);
            var exec = base.getFirst();
            if (exec.startsWith("\"") && exec.endsWith("\"")) {
                exec = exec.substring(1, exec.length() - 1);
            } else if (exec.startsWith("'") && exec.endsWith("'")) {
                exec = exec.substring(1, exec.length() - 1);
            }

            // Some commands might be joined together without splitting into multiple elements
            if (!exec.contains(" ")) {
                checkExecutable(sc, exec);
            }

            startAsync(sc, exec, b);
        }
    }

    private static void startAsync(ShellControl sc, String exec, CommandBuilder b) throws Exception {
        var cmd = sc.getShellDialect().launchAsync(b, true);
        if (b.isSensitive()) {
            TrackEvent.withDebug("Executing local application")
                    .tag("executable", exec)
                    .handle();
        } else {
            TrackEvent.withDebug("Executing local application")
                    .tag("command", b.buildFull(sc))
                    .tag("adjusted", cmd.buildFull(sc))
                    .handle();
        }
        try (var c = sc.command(cmd).start()) {
            c.discardOrThrow();
        }
    }
}
