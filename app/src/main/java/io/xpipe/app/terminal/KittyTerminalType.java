package io.xpipe.app.terminal;

import io.xpipe.app.core.AppNames;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

public interface KittyTerminalType extends ExternalTerminalType, TrackableTerminalType {

    @Override
    default boolean supportsSplitView() {
        return true;
    }

    private static FilePath getSocket() throws Exception {
        try (var sc = LocalShell.getShell().start()) {
            return sc.getSubTemporaryDirectory().join(AppNames.ofCurrent().getSnakeName() + "_kitty");
        }
    }

    private static void waitForSocket() throws Exception {
        for (int i = 0; i < 50; i++) {
            ThreadHelper.sleep(100);
            if (isRunning()) {
                return;
            }
        }

        throw ErrorEventFactory.expected(
                new IOException("Kitty did not open its remote control socket " + getSocket() + " after starting"));
    }

    // The socket file of a crashed instance stays, so check whether something accepts connections on it
    private static boolean isRunning() throws Exception {
        var socket = getSocket().asLocalPath();
        try (SocketChannel channel = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            return channel.connect(UnixDomainSocketAddress.of(socket));
        } catch (IOException e) {
            return false;
        }
    }

    // So that a leftover file can't keep a new instance from listening on the socket
    private static void deleteStaleSocket() throws Exception {
        Files.deleteIfExists(getSocket().asLocalPath());
    }

    // A newly started instance already runs the first pane in its initial window.
    // Starting it with an empty window that is closed afterwards causes the window to flicker
    private static void open(TerminalLaunchConfiguration configuration, boolean started) throws Exception {
        if (started) {
            var payload = JsonNodeFactory.instance.objectNode();
            payload.put("title", configuration.getColoredTitle());
            send("set-tab-title", payload, false);
            setLayout();
        }

        var preferTab = configuration.isPreferTabs();
        try (var sc = LocalShell.getShell().start()) {
            for (int i = started ? 1 : 0; i < configuration.getPanes().size(); i++) {
                var payload = JsonNodeFactory.instance.objectNode();
                var args = configuration
                        .getPanes()
                        .get(i)
                        .getDialectLaunchCommand()
                        .buildBaseParts(sc);
                var argsArray = payload.putArray("args");
                args.forEach(argsArray::add);
                payload.put("tab_title", configuration.getColoredTitle());

                var type = i == 0 ? (preferTab ? "tab" : "os-window") : "window";
                payload.put("type", type);
                send("launch", payload, true);

                if (i == 0) {
                    setLayout();
                }
            }
        }
    }

    private static void setLayout() throws Exception {
        var layout =
                switch (AppPrefs.get().terminalSplitStrategy().getValue()) {
                    case HORIZONTAL -> "horizontal";
                    case VERTICAL -> "vertical";
                    case BALANCED -> "grid";
                };

        var payload = JsonNodeFactory.instance.objectNode();
        payload.putArray("layouts").add(layout);
        payload.put("configured", true);
        send("set-enabled-layouts", payload, false);
    }

    private static void send(String cmd, ObjectNode payload, boolean failOnError) throws Exception {
        var json = JsonNodeFactory.instance.objectNode();
        json.put("cmd", cmd);
        json.set("payload", payload);
        json.putArray("version").add(0).add(14).add(2);
        var message = "\u001bP@kitty-cmd" + json + "\u001b\\";

        String received;
        try (var channel = SocketChannel.open(StandardProtocolFamily.UNIX);
                var selector = Selector.open()) {
            channel.connect(UnixDomainSocketAddress.of(getSocket().asLocalPath()));
            var out = ByteBuffer.wrap(message.getBytes(StandardCharsets.UTF_8));
            while (out.hasRemaining()) {
                channel.write(out);
            }
            // Kitty only closes the connection once the client has closed its side and all responses are written
            channel.shutdownOutput();
            received = readUntilClosed(channel, selector);
        }

        if (received == null) {
            throw ErrorEventFactory.expected(new IOException("Kitty did not respond to " + cmd + " command"));
        }

        var prefix = "\u001bP@kitty-cmd";
        var start = received.indexOf(prefix);
        var end = received.lastIndexOf("\u001b\\");
        if (start == -1 || end < start + prefix.length()) {
            throw ErrorEventFactory.expected(
                    new IOException("Invalid kitty response to " + cmd + " command: " + received));
        }

        var node = JacksonMapper.getDefault().readTree(received.substring(start + prefix.length(), end));
        if (!node.path("ok").asBoolean()) {
            var error = "Kitty " + cmd + " command failed: " + node.path("error").asString();
            if (failOnError) {
                throw ErrorEventFactory.expected(new IOException(error));
            }
            ErrorEventFactory.fromMessage(error).omit().handle();
        }
    }

    private static String readUntilClosed(SocketChannel channel, Selector selector) throws IOException {
        channel.configureBlocking(false);
        channel.register(selector, SelectionKey.OP_READ);
        var received = new ByteArrayOutputStream();
        var buffer = ByteBuffer.allocate(8192);
        var deadline = System.currentTimeMillis() + 10000;
        while (true) {
            var remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                return null;
            }

            selector.select(remaining);
            selector.selectedKeys().clear();
            buffer.clear();
            var read = channel.read(buffer);
            if (read == -1) {
                return received.toString(StandardCharsets.UTF_8);
            }
            received.write(buffer.array(), 0, read);
        }
    }

    @Override
    default TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    default String getWebsite() {
        return "https://github.com/kovidgoyal/kitty";
    }

    @Override
    default boolean useColoredTitle() {
        return true;
    }

    @JsonTypeName("kitty")
    @Builder
    @Jacksonized
    class Linux implements KittyTerminalType {

        @Override
        public List<WebtopApp> getRequiredWebtopApps() {
            return List.of(WebtopApp.KITTY);
        }

        @Override
        public int getProcessHierarchyOffset() {
            return LocalShell.getDialect() == ShellDialects.BASH ? 0 : 1;
        }

        public boolean isAvailable() {
            try (ShellControl pc = LocalShell.getShell()) {
                return pc.view().findProgram("kitty").isPresent();
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
                return false;
            }
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            try (var sc = LocalShell.getShell().start()) {
                ExecutableLookup.isInPathOrThrow(sc, "kitty", "Kitty", null);
            }

            var start = !isRunning();
            if (start) {
                deleteStaleSocket();
                try (var sc = LocalShell.getShell().start()) {
                    sc.command(CommandBuilder.of()
                                    .add("kitty")
                                    .add(
                                            "-o",
                                            "allow_remote_control=socket-only",
                                            "--listen-on",
                                            "unix:" + getSocket(),
                                            "--detach")
                                    .add(configuration.getPanes().getFirst().getDialectLaunchCommand()))
                            .execute();
                }
                waitForSocket();
            }
            open(configuration, start);
        }
    }

    @JsonTypeName("kitty")
    @Builder
    @Jacksonized
    class MacOs implements ExternalApplicationType.MacApplication, KittyTerminalType {

        @Override
        public int getProcessHierarchyOffset() {
            return LocalShell.getDialect() == ShellDialects.ZSH ? 1 : 0;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            var start = !isRunning();
            if (start) {
                deleteStaleSocket();
                try (var sc = LocalShell.getShell().start()) {
                    sc.command(CommandBuilder.of()
                                    .add("open", "-n", "-a", "kitty.app", "--args")
                                    .add("-o", "allow_remote_control=socket-only", "--listen-on", "unix:" + getSocket())
                                    .add(configuration.getPanes().getFirst().getDialectLaunchCommand()))
                            .execute();
                }
                waitForSocket();
            }
            open(configuration, start);
        }

        @Override
        public String getApplicationName() {
            return "kitty";
        }
    }
}
