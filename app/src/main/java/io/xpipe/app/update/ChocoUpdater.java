package io.xpipe.app.update;

import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppInstallation;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppRestart;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.UpdateChannel;
import io.xpipe.app.process.*;
import io.xpipe.app.terminal.TerminalLaunch;
import io.xpipe.app.util.Hyperlinks;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ChocoUpdater extends UpdateHandler {

    public ChocoUpdater() {
        super(true);
    }

    @Override
    public boolean supportsDirectInstallation() {
        return true;
    }

    @Override
    public boolean supportsSpecificReleaseInstallation() {
        // Only the latest version from the choco feed is offered as an update
        return false;
    }

    @Override
    public List<ModalButton> createActions() {
        var l = new ArrayList<ModalButton>();
        l.add(new ModalButton("ignore", null, true, false));
        l.add(new ModalButton(
                "checkOutUpdate",
                () -> {
                    if (getPreparedUpdate().getValue() == null) {
                        return;
                    }

                    Hyperlinks.open(getPreparedUpdate().getValue().getReleaseUrl());
                },
                false,
                false));
        l.add(new ModalButton(
                "install",
                () -> {
                    executeUpdateAndClose();
                },
                true,
                true));
        return l;
    }

    @Override
    public void executeUpdate() {
        try {
            var p = preparedUpdate.getValue();
            var performedUpdate = new PerformedUpdate(p.getVersion(), p.getBody(), p.getVersion());
            AppCache.update("performedUpdate", performedUpdate);
            AppOperationMode.executeAfterShutdown(() -> {
                var systemWide = AppInstallation.ofWindows().isSystemWide();
                var propertiesArguments = systemWide ? ", --install-arguments=\"'ALLUSERS=1'\"" : "";
                TerminalLaunch.builder()
                        .title("XPipe Updater")
                        .localScript(sc -> {
                            var pkg = "xpipe";
                            // Pin the version, otherwise choco installs whatever is the latest one at this point
                            var version = p.getVersion().indexOf('.') == p.getVersion().lastIndexOf('.')
                                    ? p.getVersion() + ".0"
                                    : p.getVersion();
                            var commandToRun = "Start-Process -Wait -Verb runAs -FilePath choco -ArgumentList upgrade, "
                                    + pkg + ", --version, " + version + ", -y" + propertiesArguments;
                            var powershell = ShellDialects.isPowershell(sc);
                            var powershellCommand = powershell
                                    ? "powershell -Command "
                                            + sc.getShellDialect().quoteArgument(commandToRun)
                                    : "powershell -Command " + commandToRun;
                            return ShellScript.lines(
                                    ShellDialects.isPowershell(sc)
                                            ? "echo \"Running choco command ...\""
                                            : "echo Running choco command ...",
                                    powershellCommand,
                                    AppRestart.getTerminalRestartCommand());
                        })
                        .launch();
            });
        } catch (Throwable t) {
            ErrorEventFactory.fromThrowable(t).handle();
            preparedUpdate.setValue(null);
        }
    }

    public synchronized AvailableRelease refreshUpdateCheckImpl(boolean first, UpdateChannel channel) throws Exception {
        var rel = AppDownloads.queryLatestVersion(first, channel);
        event("Determined latest suitable release " + rel.getTag());

        var chocoRelease = getOutdatedPackageUpdateVersion();
        // Use current release if the update is not available for choco yet
        if (chocoRelease.isEmpty()
                || (!chocoRelease.get().equals(rel.getTag())
                        && !chocoRelease.get().equals(rel.getTag() + ".0"))) {
            rel = AppRelease.ofInstaller(AppProperties.get().getVersion());
        }

        var isUpdate = isUpdate(rel.getTag());
        lastUpdateCheckResult.setValue(new AvailableRelease(
                AppProperties.get().getVersion(),
                AppDistributionType.get().getId(),
                rel.getTag(),
                rel.getBrowserUrl(),
                null,
                null,
                Instant.now(),
                isUpdate,
                channel));
        return lastUpdateCheckResult.getValue();
    }

    private Optional<String> getOutdatedPackageUpdateVersion() throws Exception {
        if (AppProperties.get().isStaging()) {
            return Optional.empty();
        }

        var pkg = "xpipe";
        var out = LocalShell.getShell()
                .command(CommandBuilder.of().add("choco", "outdated"))
                .readStdoutIfPossible();
        if (out.isEmpty()) {
            return Optional.empty();
        }

        var line = out.get()
                .lines()
                .filter(s -> {
                    var split = s.split("\\|");
                    if (split.length != 4) {
                        return false;
                    } else {
                        return split[0].equals(pkg);
                    }
                })
                .findFirst();
        if (line.isEmpty()) {
            return Optional.empty();
        }

        var v = line.get().split("\\|")[2];
        return Optional.of(v);
    }
}
