package io.xpipe.app.terminal;

import io.xpipe.app.core.AppNames;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.ExternalApplicationHelper;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.util.JacksonMapper;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Optional;

@JsonTypeName("ratspace")
@Builder
@Jacksonized
public class RatspaceTerminalType implements ExternalApplicationType.PathApplication, TrackableTerminalType {

    private static String getDefaultSessionName() {
        return AppNames.ofCurrent().getKebapName();
    }

    private static CommandBuilder sessionCommand(String session) {
        return CommandBuilder.of().add("ratspace", "-s", session);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.TABBED;
    }

    @Override
    public int getProcessHierarchyOffset() {
        return LocalShell.getDialect() == ShellDialects.BASH ? 0 : 1;
    }

    @Override
    public String getWebsite() {
        return "https://ratspace.io/";
    }

    @Override
    public boolean supportsSplitView() {
        return true;
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    public String getExecutable() {
        return "ratspace";
    }

    @Override
    public boolean detach() {
        return true;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        try (var sc = LocalShell.getShell().start()) {
            ExecutableLookup.isInPathOrThrow(sc, getExecutable(), "Ratspace");

            // If we were started from within a session, open the tabs next to us in there
            // The session might have been renamed since then, but the socket stays the same
            var ownSocket = sc.view().getEnvironmentVariable("RATSPACE_SOCKET").filter(s -> !s.isBlank());
            var ownSession = ownSocket.isPresent() ? findSession(sc, "socket", ownSocket.get()) : Optional.<JsonNode>empty();
            var name = ownSession.map(session -> session.path("name").asString()).orElse(getDefaultSessionName());

            var created = findSession(sc, "name", name).isEmpty();
            if (created) {
                createSession(sc, name);
            }

            openPanes(sc, name, configuration);

            if (created) {
                // New sessions always start with a default shell, which is not needed
                sc.command(sessionCommand(name).add("close", "pane-1")).executeAndCheck();
            }

            // A session can only be shown in one window at a time
            var attached = findSession(sc, "name", name)
                    .map(session -> session.path("attached").asBoolean())
                    .orElse(false);
            if (!attached) {
                attach(name, ownSocket.isPresent());
            }
        }
    }

    private void attach(String name, boolean startedInSession) throws Exception {
        var command = CommandBuilder.of();
        if (startedInSession) {
            // With these set, attach replaces the session shown in the current window instead of opening a new one
            command.add("env", "-u", "RATSPACE_SOCKET", "-u", "RATSPACE_PANE", "-u", "WAYLAND_DISPLAY");
        }
        command.add("ratspace", "attach", name);
        ExternalApplicationHelper.startAsync(command);
    }

    private Optional<JsonNode> findSession(ShellControl sc, String field, String value) throws Exception {
        var sessions = readJson(sc, CommandBuilder.of().add("ratspace", "session", "list", "--json"));
        for (var session : sessions) {
            if (value.equals(session.path(field).asString())) {
                return Optional.of(session);
            }
        }
        return Optional.empty();
    }

    private void createSession(ShellControl sc, String name) throws Exception {
        // A stopped session leaves a saved layout behind, which prevents creating a new one with the same name
        sc.command(CommandBuilder.of().add("ratspace", "session", "forget", name))
                .executeAndCheck();
        sc.command(CommandBuilder.of().add("ratspace", "session", "create", name))
                .execute();
    }

    private void openPanes(ShellControl sc, String session, TerminalLaunchConfiguration configuration)
            throws Exception {
        var panes = configuration.getPanes();
        var paneIds = new ArrayList<String>();
        var firstTitle = panes.size() == 1
                ? configuration.getColoredTitle()
                : panes.getFirst().getTitle();
        paneIds.add(runPane(sc, session, panes.getFirst(), firstTitle, null));
        if (panes.size() == 1) {
            return;
        }

        var tab = findTabNumber(sc, session, paneIds.getFirst());
        var splitIterator = AppPrefs.get().terminalSplitStrategy().getValue().iterator();
        for (int i = 1; i < panes.size(); i++) {
            // The focused pane is split along its longer side, the direction can't be specified
            var target = paneIds.get(splitIterator.getTargetPaneIndex());
            sc.command(sessionCommand(session).add("pane", "focus", target)).execute();
            paneIds.add(runPane(sc, session, panes.get(i), panes.get(i).getTitle(), tab));
            splitIterator.next();
        }
    }

    private String runPane(ShellControl sc, String session, TerminalPaneConfiguration pane, String title, String tab)
            throws Exception {
        var command = sessionCommand(session).add("run");
        if (tab != null) {
            command.add("--tab", tab);
        }
        command.addLiteralKeyValue("--label", createLabel(sc, session, title))
                .add("--")
                .add(pane.getDialectLaunchCommand());
        return sc.command(command).readStdoutOrThrow().strip();
    }

    private String findTabNumber(ShellControl sc, String session, String paneId) throws Exception {
        // The number in the tab id is not the tab number
        var tabs = readJson(sc, sessionCommand(session).add("tab", "list", "--json"));
        for (var tab : tabs) {
            for (var pane : tab.path("panes")) {
                if (paneId.equals(pane.asString())) {
                    return tab.path("number").asString();
                }
            }
        }
        throw ErrorEventFactory.expected(
                new IllegalStateException("Unable to find the Ratspace tab of " + paneId + " in " + tabs));
    }

    private String createLabel(ShellControl sc, String session, String title) throws Exception {
        var used = new HashSet<String>();
        for (var pane : readJson(sc, sessionCommand(session).add("pane", "list", "--json"))) {
            var label = pane.path("label");
            if (label.isString()) {
                used.add(label.asString());
            }
        }

        // Labels are limited to 96 bytes without control characters, can't look like a pane id, and have to be unique
        var base = title.replaceAll("\\p{Cc}", " ").strip();
        if (base.isEmpty() || base.startsWith("pane-")) {
            base = (AppNames.ofCurrent().getName() + " " + base).strip();
        }
        while (base.getBytes(StandardCharsets.UTF_8).length > 88) {
            base = base.substring(0, base.offsetByCodePoints(base.length(), -1));
        }

        var label = base;
        for (int i = 2; used.contains(label); i++) {
            label = base + " (" + i + ")";
        }
        return label;
    }

    private JsonNode readJson(ShellControl sc, CommandBuilder command) throws Exception {
        return JacksonMapper.getDefault().readTree(sc.command(command).readStdoutOrThrow());
    }
}
