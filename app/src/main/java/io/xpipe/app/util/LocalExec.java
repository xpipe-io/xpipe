package io.xpipe.app.util;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.TrackEvent;

import lombok.Value;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public class LocalExec {

    public static List<String> getEnvironmentVariablesToReset() {
        return List.of(
                // https://bugs.openjdk.org/browse/JDK-8360500
                "_JPACKAGE_LAUNCHER",
                // Debug mode vars
                "JAVA_EXEC",
                "CDS_JVM_OPTS",
                // Custom java vars
                "_JAVA_OPTIONS",
                "JAVA_TOOL_OPTIONS",
                "JDK_JAVA_OPTIONS",
                // Dev vars
                "XPIPE_MAPPING"
        );
    }

    public static void prepareLocalProcessEnvironment(Map<String, String> env) {
        getEnvironmentVariablesToReset().forEach(env::remove);

        // Add proxy vars
        var proxyMap = HttpProxy.getEnvironmentVariables();
        env.putAll(proxyMap);
    }

    public static Process executeAsync(String... command) {
        var list = Arrays.stream(command).filter(s -> s != null).toList();
        try {
            if (AppProperties.get().getRunMode().isDaemon()) {
                TrackEvent.withTrace("Running local command").tag("command", String.join(" ", list)).handle();
            }

            var pb = new ProcessBuilder(list)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            pb.directory(AppSystemInfo.ofCurrent().getUserHome().toFile());

            var env = pb.environment();
            prepareLocalProcessEnvironment(env);

            return pb.start();
        } catch (Exception ex) {
            if (AppProperties.get().getRunMode().isDaemon()) {
                TrackEvent.withTrace("Local command finished").tag("command", String.join(" ", list)).tag("error", ex.toString()).handle();
            }
            return null;
        }
    }

    @Value
    public static class Result {
        String stdout;
        String stderr;
        int exitCode;
    }

    public static Result readStdoutAndStderr(List<String> command) throws Exception {
        if (AppProperties.get().getRunMode().isDaemon()) {
            TrackEvent.withTrace("Running local command").tag("command", String.join(" ", command)).handle();
        }

        var pb = new ProcessBuilder(command).redirectInput(ProcessBuilder.Redirect.from(getNullFile()));
        pb.directory(AppSystemInfo.ofCurrent().getUserHome().toFile());
        prepareLocalProcessEnvironment(pb.environment());

        var process = pb.start();
        var stderr = CompletableFuture.supplyAsync(() -> {
            try {
                return new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        var stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        var exitCode = process.waitFor();
        var result = new Result(stdout.strip(), stderr.get().strip(), exitCode);
        if (AppProperties.get().getRunMode().isDaemon()) {
            TrackEvent.withTrace("Local command finished")
                    .tag("command", String.join(" ", command))
                    .tag("exitCode", exitCode)
                    .handle();
        }
        return result;
    }

    // Searches the PATH without starting any process, as that can take very long on some systems
    public static Optional<Path> findProgramInWindowsPath(String name) {
        var extensions = AppSystemInfo.ofWindows().getPathExtensions();
        var lowerName = name.toLowerCase(Locale.ROOT);
        var hasExtension = lowerName.endsWith(".exe") || extensions.stream().anyMatch(lowerName::endsWith);
        var fileNames = hasExtension
                ? List.of(name)
                : extensions.stream().map(ext -> name + ext).toList();
        try {
            for (var dir : AppSystemInfo.ofWindows().getPathEntries()) {
                for (var fileName : fileNames) {
                    var file = dir.resolve(fileName);
                    // Store app execution aliases can't be followed
                    if (Files.exists(file, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(file)) {
                        return Optional.of(file);
                    }
                }
            }
        } catch (InvalidPathException ignored) {
        }
        return Optional.empty();
    }

    private static File getNullFile() {
        return new File(OsType.ofLocal() == OsType.WINDOWS ? "NUL" : "/dev/null");
    }

    public static Optional<String> readStdoutIfPossible(String... command) {
        try {
            if (AppProperties.get().getRunMode().isDaemon()) {
                TrackEvent.withTrace("Running local command").tag("command", String.join(" ", command)).handle();
            }

            var pb = new ProcessBuilder(command)
                    .redirectInput(ProcessBuilder.Redirect.from(getNullFile()))
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            pb.directory(AppSystemInfo.ofCurrent().getUserHome().toFile());

            var env = pb.environment();
            prepareLocalProcessEnvironment(env);

            var process = pb.start();
            var out = process.getInputStream().readAllBytes();
            process.waitFor();
            if (process.exitValue() != 0) {
                return Optional.empty();
            } else {
                var s = new String(out, StandardCharsets.UTF_8).strip();
                if (AppProperties.get().getRunMode().isDaemon()) {
                    TrackEvent.withTrace("Local command finished").tag("command", String.join(" ", command)).tag("stdout", s).handle();
                }
                return Optional.of(s);
            }
        } catch (Exception ex) {
            if (AppProperties.get().getRunMode().isDaemon()) {
                TrackEvent.withTrace("Local command finished").tag("command", String.join(" ", command)).tag("error", ex.toString()).handle();
            }
            return Optional.empty();
        }
    }
}
