package io.xpipe.app.browser.menu.impl.compress;

import io.xpipe.app.browser.action.BrowserAction;
import io.xpipe.app.browser.action.BrowserActionProvider;
import io.xpipe.app.browser.file.BrowserEntry;
import io.xpipe.app.browser.file.BrowserFileSystemTabModel;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class UnzipActionProvider implements BrowserActionProvider {

    public static FilePath getTarget(FilePath name) {
        return FilePath.of(name.toString().replaceAll("\\.zip$", ""));
    }

    @Override
    public String getId() {
        return "unzip";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends BrowserAction {

        private final boolean toDirectory;

        @Override
        public void executeImpl() throws Exception {
            var sc = model.getFileSystem().getShell().orElseThrow();
            try {
                if (sc.getOsType() == OsType.WINDOWS) {
                    sc.enforceDialect(ShellDialects.POWERSHELL, p -> {
                        for (BrowserEntry entry : getEntries()) {
                            runPowershellCommand(p, model, entry);
                        }
                        return null;
                    });
                } else {
                    for (BrowserEntry entry : getEntries()) {
                        runUnzipCommand(sc, model, entry);
                    }
                }
            } finally {
                // Some files might have been extracted before a failure
                model.refreshSync();
            }
        }

        @Override
        public boolean isMutation() {
            return true;
        }

        private void runUnzipCommand(ShellControl sc, BrowserFileSystemTabModel model, BrowserEntry entry)
                throws Exception {
            var command = CommandBuilder.of()
                    .add("unzip", "-o")
                    .addFile(getArchiveArgument(sc, entry.getRawFileEntry().getPath()));
            if (toDirectory) {
                command.add("-d").addFile(getTarget(entry.getRawFileEntry().getPath()));
            }
            try {
                sc.command(command)
                        .withWorkingDirectory(
                                model.getTargetDirectoryPath(getEntries().getFirst()))
                        .execute();
            } catch (ProcessOutputException ex) {
                // Info-ZIP exits with 1 for warnings, but also for skipped files. BusyBox does the same for actual errors
                var onlyWarnings = ex.getExitCode() == 1
                        && ex.getOutput()
                                .lines()
                                .anyMatch(s -> s.startsWith("warning")
                                        || s.strip().startsWith("continuing with"))
                        && ex.getOutput().lines().noneMatch(s -> s.strip().startsWith("skipping:"));
                if (!onlyWarnings) {
                    throw ex;
                }
            }
        }

        // Info-ZIP matches the file name as a wildcard, but not its directory. Others like BusyBox take it literally
        private FilePath getArchiveArgument(ShellControl sc, FilePath archive) throws Exception {
            // FilePath also splits at backslashes, which can be part of the name here
            var path = archive.toString();
            var nameStart = path.lastIndexOf('/') + 1;
            var name = path.substring(nameStart);
            if (!name.matches(".*[\\[*?].*")) {
                return archive;
            }

            var version = sc.command(CommandBuilder.of().add("unzip", "-v")).readStdoutIfPossible();
            var escaped = name.replace("\\", "\\\\").replaceAll("[\\[*?]", "[$0]");
            return version.isPresent() && version.get().contains("Info-ZIP")
                    ? FilePath.of(path.substring(0, nameStart) + escaped)
                    : archive;
        }

        private void runPowershellCommand(ShellControl sc, BrowserFileSystemTabModel model, BrowserEntry entry)
                throws Exception {
            var workingDirectory = model.getTargetDirectoryPath(getEntries().getFirst());
            // Without a destination, a directory with the name of the archive would be created
            var target = toDirectory ? getTarget(entry.getRawFileEntry().getPath()) : workingDirectory;
            if (toDirectory) {
                // The destination is matched as a wildcard, which only works for an escaped path if it already exists
                sc.view().mkdir(target);
            }
            // Most errors are only reported as a failure with Stop, which would skip printing the exit code if not caught
            var command = CommandBuilder.of()
                    .add("try", "{", "Expand-Archive", "-Force", "-ErrorAction", "Stop", "-DestinationPath")
                    // Windows PowerShell does not escape backticks itself
                    .add(s -> "([WildcardPattern]::Escape("
                            + s.getShellDialect().cmdletFileArgument(target) + ".Replace('`','``')))")
                    .add("-LiteralPath")
                    .addCmdletFile(entry.getRawFileEntry().getPath())
                    .add("}", "catch", "{$host.ui.WriteErrorLine($_);try {throw \"Extraction failed\"} catch {}}");
            sc.command(command).withWorkingDirectory(workingDirectory).execute();
        }
    }
}
