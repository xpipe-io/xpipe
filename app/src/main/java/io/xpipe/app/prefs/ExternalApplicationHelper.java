package io.xpipe.app.prefs;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ExternalApplicationHelper {

    public static String replaceVariableArgument(String format, String variable, String value, boolean quoteLiteral) {
        // Support for legacy variables that were not upper case
        variable = variable.toUpperCase(Locale.ROOT);
        format = format.replace("$" + variable.toLowerCase(Locale.ROOT), "$" + variable.toUpperCase(Locale.ROOT));
        var substitute = quoteLiteral ? LocalShell.getDialect().literalArgument(value) : value;
        // Check if the variable is already quoted
        var quotedFormatString = format.contains("\"$" + variable + "\"");
        return format.replace(quotedFormatString ? ("\"$" + variable + "\"") : ("$" + variable), substitute);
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

        // On Windows, the arguments are passed as-is to the program, which only understands double quotes
        if (OsType.ofLocal() == OsType.WINDOWS) {
            args = convertSingleQuotedArguments(args);
        }

        try (var sc = LocalShell.getShell().start()) {
            checkExecutable(sc, exec);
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

    public static void checkExecutable(String raw) throws Exception {
        var exec = parseExecutable(raw.strip());
        if (exec == null || exec.isBlank()) {
            throw ErrorEventFactory.expected(new IllegalArgumentException("Invalid command: " + raw));
        }

        try (var sc = LocalShell.getShell().start()) {
            checkExecutable(sc, exec);
        }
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
