package io.xpipe.app.terminal;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.ExternalApplicationHelper;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.NativeWinWindowControl;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.util.WindowsRegistry;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.SneakyThrows;
import lombok.extern.jackson.Jacksonized;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public interface WezTerminalType extends ExternalTerminalType, TrackableTerminalType {

    @Override
    default TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    default String getWebsite() {
        return "https://wezfurlong.org/wezterm/index.html";
    }

    @Override
    default boolean supportsSplitView() {
        return true;
    }

    @Override
    default boolean useColoredTitle() {
        return true;
    }

    default Path getSocketDir() {
        if (OsType.ofLocal() == OsType.LINUX) {
            return AppSystemInfo.ofLinux().getRuntimeDir().resolve("wezterm");
        } else {
            return AppSystemInfo.ofCurrent().getUserHome().resolve(".local", "share", "wezterm");
        }
    }

    default Optional<Path> waitForInstanceStart(int count, Set<Path> excludedSockets) {
        // The socket directory might not exist yet on the first launch, so keep waiting for it
        for (int i = 0; i < count; i++) {
            ThreadHelper.sleep(100);
            var active = getActiveSocket(excludedSockets);
            if (active.isPresent()) {
                return active;
            }
        }

        return Optional.empty();
    }

    default Set<Path> listSockets() {
        Path dir = getSocketDir();
        if (!Files.exists(dir)) {
            return Set.of();
        }

        try (var stream = Files.list(dir)) {
            return stream.filter(path -> path.getFileName().toString().contains("gui-sock"))
                    .collect(Collectors.toSet());
        } catch (IOException ignored) {
            return Set.of();
        }
    }

    default Optional<Path> getActiveSocket(Set<Path> excludedSockets) {
        Path dir = getSocketDir();
        if (!Files.exists(dir)) {
            return Optional.empty();
        }

        try (var stream = Files.list(dir)) {
            var files = stream.sorted(Comparator.<Path, Instant>comparing(path -> {
                                try {
                                    return Files.getLastModifiedTime(path).toInstant();
                                } catch (IOException e) {
                                    return Instant.MIN;
                                }
                            })
                            .reversed())
                    .toList();
            for (Path file : files) {
                if (file.getFileName().toString().contains("gui-sock") && !excludedSockets.contains(file)) {
                    try (SocketChannel channel = SocketChannel.open(StandardProtocolFamily.UNIX)) {
                        if (channel.connect(UnixDomainSocketAddress.of(file))) {
                            if (channel.isConnected()) {
                                return Optional.of(file);
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (IOException ignored) {
        }

        return Optional.empty();
    }

    @Override
    default void launch(TerminalLaunchConfiguration configuration) throws Exception {
        var base = getWeztermCommandBase();
        var activeSocket = waitForInstanceStart(1, Set.of());
        var paneId = "0";
        // Always start a new window for split panes as we can't find the pane index to start with
        if (activeSocket.isEmpty() || configuration.getPanes().size() > 1 || !configuration.isPreferTabs()) {
            var gui = CommandBuilder.of().add(base.buildSimple().replace("wezterm.exe", "wezterm-gui.exe"));

            if (configuration.isDock()) {
                gui.add("--config", "hide_tab_bar_if_only_one_tab=false");
                gui.add("--config", "use_fancy_tab_bar=true");
                gui.add("--config", "enable_tab_bar=true");
                gui.add("--config", "window_close_confirmation='NeverPrompt'");
            }

            var command = CommandBuilder.of().add(gui).add("start");

            if (configuration.isDock()) {
                var dockBounds = TerminalDockHubManager.getDockLaunchBounds();
                var bounds = dockBounds.orElseGet(() -> NativeWinWindowControl.MAIN_WINDOW.getBounds());
                // WezTerm does not launch with negative coordinates
                var x = Math.max(bounds.getX(), 0);
                var y = Math.max(bounds.getY() + (dockBounds.isPresent() ? 0 : 28), 0);
                command.add("--position").addQuoted(x + "," + y);
            }

            command.add("--always-new-process")
                    .add(configuration.getPanes().getFirst().getDialectLaunchCommand());
            // Each process creates its own socket, so we have to find the one of our new process
            // Otherwise we would send the following commands to an already running instance
            var existingSockets = listSockets();
            ExternalApplicationHelper.startAsync(command);
            activeSocket = waitForInstanceStart(50, existingSockets);
            if (activeSocket.isEmpty()) {
                return;
            }
        } else {
            var command = CommandBuilder.of()
                    .add(base)
                    .add("cli", "spawn")
                    .add(configuration.getPanes().getFirst().getDialectLaunchCommand());
            command.fixedEnvironment("WEZTERM_UNIX_SOCKET", activeSocket.get().toString());
            paneId = LocalShell.getShell()
                    .command(command)
                    .withWorkingDirectory(FilePath.of(getSocketDir()))
                    .readStdoutOrThrow();
        }

        var titleCommand = CommandBuilder.of()
                .add(base)
                .add("cli", "set-tab-title")
                .add("--pane-id", paneId)
                .addLiteral(configuration.getColoredTitle());
        titleCommand.fixedEnvironment("WEZTERM_UNIX_SOCKET", activeSocket.get().toString());
        LocalShell.getShell()
                .command(titleCommand)
                .withWorkingDirectory(FilePath.of(getSocketDir()))
                .execute();

        if (configuration.getPanes().size() > 1) {
            var direction = AppPrefs.get().terminalSplitStrategy().getValue();
            var directionIterator = direction.iterator();
            for (int i = 1; i < configuration.getPanes().size(); i++) {
                LocalShell.getShell()
                        .command(CommandBuilder.of()
                                .add(base)
                                .add("cli", "split-pane")
                                .addIf(
                                        directionIterator.getSplitDirection()
                                                == TerminalSplitStrategy.SplitDirection.HORIZONTAL,
                                        "--horizontal")
                                .addIf(
                                        directionIterator.getSplitDirection()
                                                == TerminalSplitStrategy.SplitDirection.VERTICAL,
                                        "--bottom")
                                .add("--pane-id", "" + directionIterator.getTargetPaneIndex())
                                .add("--percent", "50")
                                .add(configuration.getPanes().get(i).getDialectLaunchCommand())
                                .fixedEnvironment(
                                        "WEZTERM_UNIX_SOCKET",
                                        activeSocket.get().toString()))
                        .withWorkingDirectory(FilePath.of(getSocketDir()))
                        .execute();
                directionIterator.next();
            }
        }
    }

    CommandBuilder getWeztermCommandBase() throws Exception;

    @JsonTypeName("wezterm")
    @Builder
    @Jacksonized
    class Windows implements ExternalApplicationType.WindowsType, ExternalTerminalType, WezTerminalType {

        @Override
        public TerminalDockMode getDockMode() {
            return TerminalDockMode.BORDERLESS;
        }

        @Override
        public CommandBuilder getWeztermCommandBase() {
            return CommandBuilder.of().addFile(findExecutable());
        }

        @Override
        public boolean detach() {
            return true;
        }

        @Override
        public String getExecutable() {
            return "wezterm";
        }

        @Override
        public Optional<Path> determineInstallation() {
            try {
                var foundKey = WindowsRegistry.local()
                        .findKeyForEqualValueMatchRecursive(
                                WindowsRegistry.HKEY_LOCAL_MACHINE,
                                "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
                                "http://wezfurlong.org/wezterm");
                if (foundKey.isPresent()) {
                    var installKey = WindowsRegistry.local()
                            .readStringValueIfPresent(
                                    foundKey.get().getHkey(), foundKey.get().getKey(), "InstallLocation");
                    if (installKey.isPresent()) {
                        return installKey.map(p -> p + "\\wezterm.exe").map(Path::of);
                    }
                }
            } catch (Exception ex) {
                ErrorEventFactory.fromThrowable(ex).omit().handle();
            }

            try {
                if (ExecutableLookup.isInLocalPath("wezterm")) {
                    return Optional.of(Path.of("wezterm"));
                }
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
            }

            return Optional.empty();
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            // WezTerm does not focus the window
            var listener = new TerminalView.Listener() {
                @Override
                @SneakyThrows
                public void onSessionOpened(TerminalView.ShellSession session) {
                    TerminalView.get().removeListener(this);
                    if (session.getTerminal() instanceof TerminalView.ControllableTerminalSession t) {
                        t.getControllable().moveToFront();
                        t.getControllable().focus();
                    }
                }
            };
            TerminalView.get().addListener(listener);

            WezTerminalType.super.launch(configuration);
        }
    }

    @JsonTypeName("wezterm")
    @Builder
    @Jacksonized
    class Linux implements ExternalApplicationType.LinuxApplication, WezTerminalType {

        @Override
        public List<WebtopApp> getRequiredWebtopApps() {
            return List.of(WebtopApp.WEZTERM);
        }

        @Override
        public CommandBuilder getWeztermCommandBase() throws Exception {
            return getCommandBase();
        }

        @Override
        public String getExecutable() {
            return "wezterm";
        }

        @Override
        public boolean detach() {
            return true;
        }

        public boolean isAvailable() {
            try {
                return ExecutableLookup.isInLocalPath("wezterm");
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
                return false;
            }
        }

        @Override
        public String getFlatpakId() {
            return "org.wezfurlong.wezterm";
        }
    }

    @JsonTypeName("wezterm")
    @Builder
    @Jacksonized
    class MacOs implements ExternalApplicationType.MacApplication, WezTerminalType {

        @Override
        public CommandBuilder getWeztermCommandBase() throws Exception {
            var app = findApp();
            if (app.isEmpty()) {
                throw ErrorEventFactory.expected(new IllegalStateException("Unable to find installed " + getApplicationName() + ".app"));
            }

            var path = app.get();
            return CommandBuilder.of()
                    .addFile(path.resolve("Contents").resolve("MacOS").resolve("wezterm"));
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            // WezTerm does not focus the window
            var listener = new TerminalView.Listener() {
                @Override
                @SneakyThrows
                public void onSessionOpened(TerminalView.ShellSession session) {
                    TerminalView.get().removeListener(this);
                    focus();
                }
            };
            TerminalView.get().addListener(listener);

            WezTerminalType.super.launch(configuration);
        }

        @Override
        public String getApplicationName() {
            return "WezTerm";
        }
    }
}
