package io.xpipe.app.terminal;

import io.xpipe.app.comp.base.MarkdownComp;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.ThreadHelper;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@JsonTypeName("rex")
@Builder
@Jacksonized
public class RexTerminalType implements ExternalApplicationType.MacApplication, TrackableTerminalType {

    private static final List<String> APP_NAMES = List.of("Rex", "Rex Beta");

    private static boolean sessionsCleared;

    private static String getSessionLabel() {
        return AppNames.ofCurrent().getKebapName();
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.TABBED;
    }

    @Override
    public int getProcessHierarchyOffset() {
        // The shell's parent is the Rex server daemon, not the GUI app
        return 0;
    }

    @Override
    public String getWebsite() {
        return "https://superlogical.com/";
    }

    @Override
    public boolean supportsSplitView() {
        return true;
    }

    @Override
    public boolean useColoredTitle() {
        return false;
    }

    @Override
    public String getApplicationName() {
        return "Rex";
    }

    @Override
    public Optional<Path> findApp() throws Exception {
        for (var name : APP_NAMES) {
            for (var dir : List.of(
                    Path.of("/Applications"),
                    AppSystemInfo.ofCurrent().getUserHome().resolve("Applications"))) {
                var app = dir.resolve(name + ".app");
                if (Files.exists(app)) {
                    return Optional.of(app);
                }
            }
        }

        try (ShellControl pc = LocalShell.getShell().start()) {
            var out = pc.command(
                            "mdfind -literal 'kMDItemCFBundleIdentifier = \"com.superlogical.rex\"' -onlyin /Applications -onlyin ~/Applications")
                    .readStdoutIfPossible();
            if (out.isEmpty() || out.get().isBlank()) {
                return Optional.empty();
            }
            return out.get()
                    .lines()
                    .map(Path::of)
                    .filter(p -> p.getFileName().toString().endsWith(".app"))
                    .findFirst();
        }
    }

    private Optional<String> getInstalledAppName() throws Exception {
        var app = findApp();
        if (app.isEmpty()) {
            return Optional.empty();
        }

        var name = app.get().getFileName().toString();
        return Optional.of(name.substring(0, name.length() - ".app".length()));
    }

    @Override
    public void focus() {
        try {
            var app = findApp();
            if (app.isEmpty()) {
                return;
            }

            LocalShell.getShell()
                    .command(CommandBuilder.of().add("open", "-a").addFile(app.get()))
                    .execute();
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
    }

    private void showSession(String sessionId) {
        try {
            var name = getInstalledAppName();
            if (name.isEmpty()) {
                return;
            }

            // AppleScript session ids are prefixed with the app's host id, which the CLI doesn't know
            var script = "tell application \"%s\" to show (first session whose id ends with \"/%s\")"
                    .formatted(name.get(), sessionId);
            try (ShellControl pc = LocalShell.getShell().start()) {
                // A freshly started app does not list any sessions until it has loaded them
                for (int i = 0; i < 20; i++) {
                    if (pc.osascriptCommand(script).executeAndCheck()) {
                        return;
                    }
                    ThreadHelper.sleep(250);
                }
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
        }
    }

    private Optional<String> findAppClient(CommandBuilder base) throws Exception {
        var out = LocalShell.getShell()
                .command(CommandBuilder.of().add(base).add("client", "ls", "--json"))
                .readStdoutOrThrow();
        var clients = JacksonMapper.getDefault().readTree(out).get("clients");
        if (clients == null) {
            return Optional.empty();
        }

        for (var client : clients) {
            var id = client.get("client_id");
            var info = client.get("info");
            var principal = client.get("principal");
            if (id == null || info == null || principal == null) {
                continue;
            }

            // Other devices can be attached to the server as well, we only want the app on this system
            // The server also keeps listing the client of an app that was quit, in the lost state
            var kind = info.get("kind");
            var transport = principal.get("transport");
            var state = client.get("connection_state");
            if (kind != null
                    && "app".equals(kind.asString())
                    && transport != null
                    && "unix".equals(transport.asString())
                    && state != null
                    && "connected".equals(state.asString())) {
                return Optional.of(id.asString());
            }
        }
        return Optional.empty();
    }

    private enum SelectResult {
        SELECTED,
        REFUSED,
        FAILED
    }

    // The app keeps its own tab selection and does not follow the active window of the server.
    // Tabs that were created through the CLI are only shown by its session.select action.
    // The app refuses actions from other clients unless remote control is enabled in its settings.
    private SelectResult selectWindow(CommandBuilder base, String sessionId, String windowId) {
        try {
            // The action needs a running app with a window, which can take a moment if we have to start it
            for (int i = 0; i < 40; i++) {
                var client = findAppClient(base);
                if (client.isPresent()) {
                    try (var cc = LocalShell.getShell()
                            .command(CommandBuilder.of()
                                    .add(base)
                                    .add("-C", client.get())
                                    .add("do", "session.select")
                                    .add("session_id=" + sessionId)
                                    .add("window_id=" + windowId))
                            .start()) {
                        var out = cc.readStdoutAndStderr();
                        if (cc.getExitCode() == 0) {
                            return SelectResult.SELECTED;
                        }

                        if (out[1].contains("Remote Control")) {
                            return SelectResult.REFUSED;
                        }

                        if (!out[1].contains("no window") && !out[1].contains("reconnect")) {
                            return SelectResult.FAILED;
                        }
                    }
                }

                if (i == 0) {
                    // Starts the app if needed and makes it open a window if it has none
                    focus();
                }
                ThreadHelper.sleep(250);
            }
            return SelectResult.FAILED;
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
            return SelectResult.FAILED;
        }
    }

    private SelectResult selectWindowOrAsk(CommandBuilder base, String sessionId, String windowId) {
        var result = selectWindow(base, sessionId, windowId);
        if (result == SelectResult.REFUSED && askForRemoteControl()) {
            result = selectWindow(base, sessionId, windowId);
        }
        return result;
    }

    // Remote control can only be enabled by the user in the app itself, so we ask for it once
    private synchronized boolean askForRemoteControl() {
        if (AppCache.getBoolean("rexSetup", false)) {
            return false;
        }
        AppCache.update("rexSetup", true);

        var text = AppI18n.get().getMarkdownTranslation("app:rexSetup");
        var modal = ModalOverlay.of("rexSetup", new MarkdownComp(text, s -> s, false).prefWidth(550));
        modal.addButton(new ModalButton("openSettings", this::openSettings, false, false));
        modal.addButton(ModalButton.ok());
        modal.showAndWait();
        return true;
    }

    private void openSettings() {
        ThreadHelper.runFailableAsync(() -> {
            var app = findApp();
            if (app.isEmpty()) {
                return;
            }

            LocalShell.getShell()
                    .command(CommandBuilder.of()
                            .add("open", "-a")
                            .addFile(app.get())
                            .add("rex://settings/general"))
                    .execute();
        });
    }

    private CommandBuilder getCliBase() throws Exception {
        var app = findApp();
        if (app.isEmpty()) {
            throw ErrorEventFactory.expected(new IllegalStateException("Unable to find installed Rex.app"));
        }

        var cli = app.get()
                .resolve("Contents")
                .resolve("Helpers")
                .resolve("Rex Server.rex")
                .resolve("Contents")
                .resolve("MacOS")
                .resolve("rex");
        if (!Files.exists(cli)) {
            throw ErrorEventFactory.expected(new IllegalStateException(
                    "Unable to find the rex command line tool in " + app.get()));
        }

        return CommandBuilder.of().addFile(cli);
    }

    private static Path getServerSocket() {
        return AppSystemInfo.ofCurrent()
                .getUserHome()
                .resolve("Library", "Application Support", "rex", "server.sock");
    }

    private static boolean isServerReachable() {
        try (var channel = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            channel.connect(UnixDomainSocketAddress.of(getServerSocket()));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    // If the rex CLI has to start the server itself, macOS considers us responsible for it.
    // The server outlives us, which keeps our dock entry in the running state after we quit.
    // Starting the app through LaunchServices makes it start the server on its own instead.
    private void ensureServerStarted() throws Exception {
        if (isServerReachable()) {
            return;
        }

        var app = findApp();
        if (app.isEmpty()) {
            return;
        }

        LocalShell.getShell()
                .command(CommandBuilder.of().add("open", "-g", "-a").addFile(app.get()))
                .execute();
        for (int i = 0; i < 100; i++) {
            if (isServerReachable()) {
                return;
            }
            ThreadHelper.sleep(100);
        }
    }

    private List<String> findSessions(CommandBuilder base) throws Exception {
        var out = LocalShell.getShell()
                .command(CommandBuilder.of().add(base).add("ls", "--json"))
                .readStdoutOrThrow();
        var sessions = JacksonMapper.getDefault().readTree(out).get("sessions");
        var ids = new ArrayList<String>();
        if (sessions == null) {
            return ids;
        }

        for (var session : sessions) {
            var label = session.get("label");
            var id = session.get("session_id");
            if (label != null && id != null && getSessionLabel().equals(label.asString())) {
                ids.add(id.asString());
            }
        }
        return ids;
    }

    private Optional<String> findSession(CommandBuilder base) throws Exception {
        return findSessions(base).stream().findFirst();
    }

    private void clearSessionsOnFirstLaunch(CommandBuilder base) throws Exception {
        synchronized (RexTerminalType.class) {
            if (sessionsCleared) {
                return;
            }
            sessionsCleared = true;
        }

        var ids = findSessions(base);
        if (ids.isEmpty()) {
            return;
        }

        LocalShell.getShell()
                .command(CommandBuilder.of().add(base).add("kill").addAll(ids))
                .execute();
    }

    private CommandBuilder getPaneArguments(TerminalPaneConfiguration pane, String labelFlag) {
        // The script already contains the full launcher, so run it directly without the login shell
        return CommandBuilder.of()
                .add("--keep-open")
                .add("--shell=none")
                .add(labelFlag)
                .addLiteral(pane.getTitle())
                .add("--json")
                .add("--")
                .add(pane.getDialectLaunchCommand());
    }

    private static Optional<String> readString(String json, String field) {
        var node = JacksonMapper.getDefault().readTree(json).get(field);
        return node != null ? Optional.of(node.asString()) : Optional.empty();
    }

    // rex run and rex split return their ids at the top level, rex new nests them in initial_windows
    private static JsonNode readWindowNode(String json) {
        var tree = JacksonMapper.getDefault().readTree(json);
        var windows = tree.get("initial_windows");
        return windows != null && !windows.isEmpty() ? windows.get(0) : tree;
    }

    private static Optional<String> readWindowId(String json) throws Exception {
        var id = readWindowNode(json).get("window_id");
        return id != null ? Optional.of(id.asString()) : Optional.empty();
    }

    private static List<String> readBlockIds(String json) throws Exception {
        var ids = new ArrayList<String>();
        var blocks = readWindowNode(json).get("block_ids");
        if (blocks != null) {
            for (var b : blocks) {
                ids.add(b.asString());
            }
        }
        return ids;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        var base = getCliBase();
        var first = configuration.getPanes().getFirst();

        ensureServerStarted();
        clearSessionsOnFirstLaunch(base);
        var existing = findSession(base);

        // rex new labels its first window with --window while rex run labels the block with --label
        var create = existing.isPresent()
                ? CommandBuilder.of()
                        .add(base)
                        .add("run")
                        .add("-s", existing.get())
                        .add(getPaneArguments(first, "--label"))
                : CommandBuilder.of()
                        .add(base)
                        .add("new")
                        .add(getSessionLabel())
                        .add(getPaneArguments(first, "--window"));
        var out = LocalShell.getShell().command(create).readStdoutOrThrow();
        var sessionId = existing.isPresent()
                ? existing.get()
                : readString(out, "session_id")
                        .orElseThrow(() -> ErrorEventFactory.expected(
                                new IllegalStateException("Unable to determine the Rex session id from " + out)));

        // The tab shows the window label, which rex run doesn't set
        var windowId = readWindowId(out);
        if (existing.isPresent() && windowId.isPresent()) {
            LocalShell.getShell()
                    .command(CommandBuilder.of()
                            .add(base)
                            .add("window", "rename")
                            .add("-s", sessionId)
                            .add(windowId.get())
                            .addLiteral(first.getTitle()))
                    .execute();
        }

        var blockIds = readBlockIds(out);
        if (configuration.getPanes().size() > 1 && !blockIds.isEmpty()) {
            var directionIterator = AppPrefs.get().terminalSplitStrategy().getValue().iterator();
            for (int i = 1; i < configuration.getPanes().size(); i++) {
                var anchor = blockIds.get(Math.min(directionIterator.getTargetPaneIndex(), blockIds.size() - 1));
                var vertical =
                        directionIterator.getSplitDirection() == TerminalSplitStrategy.SplitDirection.VERTICAL;
                var split = CommandBuilder.of()
                        .add(base)
                        .add("split")
                        .add("-s", sessionId)
                        .add("-b", anchor)
                        .add("--split=" + (vertical ? "below" : "right"))
                        .add("--ratio", "50")
                        .add(getPaneArguments(configuration.getPanes().get(i), "--label"));
                var splitOut = LocalShell.getShell().command(split).readStdoutOrThrow();
                blockIds.addAll(readBlockIds(splitOut));
                directionIterator.next();
            }
        }

        var selected =
                windowId.isPresent() ? selectWindowOrAsk(base, sessionId, windowId.get()) : SelectResult.FAILED;
        if (selected != SelectResult.SELECTED) {
            // This can only show the session with the tab that the app selected last
            showSession(sessionId);
        }

        // Activation requests of the app itself can be refused while another app is active, open -a is not
        focus();
    }
}
