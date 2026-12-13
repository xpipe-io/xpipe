package io.xpipe.app.process;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.OsType;

import java.util.Map;

// Runs programs that require a terminal without one, e.g. for agents, in a pseudo-terminal created by script.
// Only supported on Linux and macOS
public class PseudoTerminal {

    // The command runs in the shell of the session, so that it can be quoted with the syntax of the session.
    // The id, if any, marks script itself, so that it can be stopped from another session
    public static String wrap(ShellControl sc, String command, Map<String, String> environment, String id)
            throws Exception {
        var d = sc.getShellDialect();
        // Started without a lookup in the PATH, so it has to be an absolute path
        var shell = sc.view()
                .findProgram(d.getExecutableName())
                .orElseThrow(() -> ErrorEventFactory.expected(new IllegalStateException(
                        "The shell " + d.getExecutableName() + " could not be found in the PATH")));
        // Without a terminal on our side, the pseudo-terminal would not have a size
        var inner = d.literalArgument((id != null ? "true " + id + "; " : "") + "stty cols 120 rows 40; " + command);
        // env works in every shell and also applies after the elevation, which might reset the environment
        var env = new StringBuilder("env");
        environment.forEach((name, value) -> env.append(" ").append(d.literalArgument(name + "=" + value)));
        if (sc.getOsType() == OsType.MACOS) {
            return env + " script -q /dev/null " + d.fileArgument(shell) + " -c " + inner;
        }

        // script -c runs the command with the shell from SHELL instead of the login shell of the user
        env.append(" ").append(d.literalArgument("SHELL=" + shell));
        return env + " script -qfec " + inner + " /dev/null";
    }

    public static CommandControl of(CommandControl command, String id) throws Exception {
        var sc = command.getParent();
        if (sc.getOsType() == OsType.WINDOWS) {
            throw ErrorEventFactory.expected(new UnsupportedOperationException(
                    "Running this without a terminal is only supported if the system runs Linux or macOS"));
        }

        // The elevation stays outside, a sudo password prompt within the terminal can't be answered.
        // A dumb terminal is not enough for programs like screen
        var wrapped = wrap(sc, command.getTerminalCommand().buildFull(sc), Map.of("TERM", "vt100"), id);
        return sc.command(wrapped).elevated(command.getElevationFunction());
    }

    public static void stop(ShellControl sc, String id, ElevationFunction elevation) throws Exception {
        // The bracket keeps the pattern from matching the command line of an elevation wrapper running pkill itself.
        // Once script has ended, the program in its pseudo-terminal receives a hangup signal
        var pattern = "[" + id.charAt(0) + "]" + id.substring(1);
        sc.command(CommandBuilder.of().add("pkill", "-f").addLiteral(pattern))
                .elevated(elevation)
                .executeAndCheck();
    }
}
