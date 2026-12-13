package io.xpipe.app.webtop;

import io.xpipe.app.agent.AgentProxyManager;
import io.xpipe.app.core.AppInstallation;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.terminal.ExternalTerminalType;
import io.xpipe.app.terminal.TerminalExitBehavior;
import io.xpipe.app.terminal.TerminalLaunch;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.GlobalTimer;

import lombok.Getter;
import lombok.SneakyThrows;
import org.apache.commons.io.FilenameUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

@Getter
public class WebtopAppListManager {

    private static WebtopAppListManager INSTANCE;

    public static WebtopAppListManager get() {
        return INSTANCE;
    }

    @SneakyThrows
    public static void init() {
        if (AppDistributionType.get() != AppDistributionType.WEBTOP) {
            return;
        }

        var m = new WebtopAppListManager();
        m.load();
        INSTANCE = m;
        INSTANCE.showDialogIfNeeded();

        AppPrefs.get().passwordManager().addListener((observable, oldValue, newValue) -> {
            INSTANCE.showDialogIfNeeded();
        });

        AppPrefs.get().externalEditor().addListener((observable, oldValue, newValue) -> {
            INSTANCE.showDialogIfNeeded();
        });

        AppPrefs.get().terminalType().addListener((observable, oldValue, newValue) -> {
            INSTANCE.showDialogIfNeeded();
        });

        AppPrefs.get().terminalMultiplexer().addListener((observable, oldValue, newValue) -> {
            INSTANCE.showDialogIfNeeded();
        });

        AppPrefs.get().agent().addListener((observable, oldValue, newValue) -> {
            INSTANCE.showDialogIfNeeded();
        });

        GlobalTimer.scheduleUntil(Duration.ofSeconds(10), false, () -> {
            try {
                INSTANCE.refreshInstalled();
                return false;
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).handle();
                return true;
            }
        });
    }

    private final Set<WebtopApp> available = new LinkedHashSet<>();
    private final Set<WebtopApp> installed = new LinkedHashSet<>();
    private final Set<WebtopApp> selected = new LinkedHashSet<>();

    public boolean showDialogIfNeeded(WebtopApp app) {
        // Callers asking for a specific app should only be blocked if that app is missing, not any other required app
        if (app != null && (installed.contains(app) || !available.contains(app))) {
            return false;
        }

        var req = queryRequired();
        var l = new ArrayList<WebtopApp>();
        l.addAll(req);
        if (app != null && !l.contains(app)) {
            l.add(app);
        }
        // Apps that are not part of this image can't be installed with the dialog
        l.removeIf(webtopApp -> !available.contains(webtopApp));
        if (!installed.containsAll(l)) {
            WebtopAppListDialog.show(l, app != null);
            return true;
        } else {
            return false;
        }
    }

    public boolean showDialogIfNeeded() {
        return showDialogIfNeeded(null);
    }

    void refreshSelected() throws Exception {
        selected.clear();
        var selectedDir = AppSystemInfo.ofCurrent().getUserHome().resolve(".xpipe", "webtop", "installed");
        if (Files.isDirectory(selectedDir)) {
            try (var stream = Files.list(selectedDir).sorted()) {
                var selectedFiles = stream.toList();
                for (Path selectedFile : selectedFiles) {
                    var name = selectedFile.getFileName().toString();
                    var app = WebtopApp.fromString(name);
                    if (app.isPresent() && available.contains(app.get())) {
                        selected.add(app.get());
                    }
                }
            }
        }
    }

    private void refreshInstalled() throws Exception {
        installed.clear();
        var installedDir = Path.of("/apps/installed");
        if (Files.isDirectory(installedDir)) {
            try (var stream = Files.list(installedDir).sorted()) {
                var installedFiles = stream.toList();
                for (Path installedFile : installedFiles) {
                    var name = FilenameUtils.getBaseName(
                            installedFile.getFileName().toString());
                    var app = WebtopApp.fromString(name);
                    if (app.isPresent() && available.contains(app.get())) {
                        installed.add(app.get());
                    }
                }
            }
        }
    }

    private Set<WebtopApp> queryRequired() {
        var p = AppPrefs.get();
        var all = new LinkedHashSet<WebtopApp>();

        var pwman = p.passwordManager().getValue();
        if (pwman != null) {
            all.addAll(pwman.getRequiredWebtopApps());
        }

        var multiplexer = p.terminalMultiplexer().getValue();
        if (multiplexer != null) {
            all.addAll(multiplexer.getRequiredWebtopApps());
        }

        var terminal = p.terminalType().getValue();
        if (terminal != null) {
            all.addAll(terminal.getRequiredWebtopApps());
        }

        var editor = p.externalEditor().getValue();
        if (editor != null) {
            all.addAll(editor.getRequiredWebtopApps());
        }

        var agent = p.agent().getValue();
        if (agent != null && !AgentProxyManager.isProxyConfigured()) {
            all.addAll(agent.getRequiredWebtopApps());
        }

        try {
            var fromStores = DataStorage.get().getStoreEntries().stream()
                    .filter(entry -> entry.getValidity().isUsable())
                    .flatMap(entry -> entry.getProvider().getRequiredWebtopApps(entry).stream())
                    .toList();
            all.addAll(fromStores);
        } catch (Exception e) {
            // Guard against exceptions in provider method
            ErrorEventFactory.fromThrowable(e).handle();
        }
        return all;
    }

    private void load() throws Exception {
        var availableDir = Path.of("/apps/available");
        if (Files.isDirectory(availableDir)) {
            try (var stream = Files.list(availableDir).sorted()) {
                var availableFiles = stream.toList();
                for (Path availableFile : availableFiles) {
                    var name = FilenameUtils.getBaseName(
                            availableFile.getFileName().toString());
                    var app = WebtopApp.fromString(name);
                    if (app.isPresent()) {
                        available.add(app.get());
                    }
                }
            }
        } else {
            available.addAll(Arrays.asList(WebtopApp.values()));
        }

        refreshInstalled();
        refreshSelected();
    }

    public void install(List<WebtopApp> requested) throws Exception {
        var toInstall = new ArrayList<>(requested);
        toInstall.removeIf(webtopApp -> !available.contains(webtopApp));

        var selectedDir = AppSystemInfo.ofCurrent().getUserHome().resolve(".xpipe", "webtop", "installed");
        Files.createDirectories(selectedDir);
        for (WebtopApp webtopApp : toInstall) {
            var file = selectedDir.resolve(webtopApp.getId());
            if (!Files.exists(file)) {
                Files.createFile(file);
            }
            this.selected.add(webtopApp);
        }

        var selectedToRemove = new ArrayList<>(selected);
        toInstall.forEach(selectedToRemove::remove);
        selectedToRemove.removeAll(installed);
        for (WebtopApp webtopApp : selectedToRemove) {
            var file = selectedDir.resolve(webtopApp.getId());
            Files.deleteIfExists(file);
            this.selected.remove(webtopApp);
        }

        var remaining = new ArrayList<>(toInstall);
        remaining.removeAll(installed);
        if (remaining.isEmpty()) {
            return;
        }

        var requiresRestart = remaining.stream().anyMatch(webtopApp -> webtopApp.isRequiresRestart());
        var command = "/apps/install.sh "
                + remaining.stream().map(webtopApp -> webtopApp.getId()).collect(Collectors.joining(" "));
        var exec = "'" + AppInstallation.ofCurrent().getCliExecutablePath() + "'";
        var endCommand =
                requiresRestart ? " && " + exec + " daemon stop --wait && " + exec + " open" : ";" + exec + " open";

        var termPref = AppPrefs.get().terminalType().getValue();
        var term = termPref == null || !termPref.isAvailable()
                ? ExternalTerminalType.determineFallbackTerminalToOpen(termPref, true)
                : null;

        TerminalLaunch.builder()
                .title("Install packages")
                .localScript(ShellScript.lines(command + endCommand))
                .exitBehavior(TerminalExitBehavior.pause())
                .terminal(term)
                .launch();
    }
}
