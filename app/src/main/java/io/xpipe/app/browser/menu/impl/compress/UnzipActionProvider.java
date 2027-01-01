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
                // Info-ZIP exits with 1 if there were only warnings, but BusyBox does the same for actual errors
                var onlyWarnings = ex.getExitCode() == 1
                        && ex.getOutput().lines().anyMatch(s -> s.startsWith("warning"));
                if (!onlyWarnings) {
                    throw ex;
                }
            }
        }

        // Info-ZIP matches the file name as a wildcard, but not its directory. Others like BusyBox take it literally
        private FilePath getArchiveArgument(ShellControl sc, FilePath archive) throws Exception {
            var name = archive.getFileName();
            var escaped = name.replaceAll("[\\[*?]", "[$0]");
            if (escaped.equals(name)) {
                return archive;
            }

            var version = sc.command(CommandBuilder.of().add("unzip", "-v")).readStdoutIfPossible();
            return version.isPresent() && version.get().contains("Info-ZIP")
                    ? archive.getParent().join(escaped)
                    : archive;
        }

        private void runPowershellCommand(ShellControl sc, BrowserFileSystemTabModel model, BrowserEntry entry)
                throws Exception {
            var command = CommandBuilder.of().add("Expand-Archive", "-Force");
            if (toDirectory) {
                var target = getTarget(entry.getRawFileEntry().getPath());
                command.add("-DestinationPath").addCmdletFile(target);
            }
            command.add("-LiteralPath").addCmdletFile(entry.getRawFileEntry().getPath());
            sc.command(command)
                    .withWorkingDirectory(
                            model.getTargetDirectoryPath(getEntries().getFirst()))
                    .execute();
        }
    }
}
