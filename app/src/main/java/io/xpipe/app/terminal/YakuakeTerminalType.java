package io.xpipe.app.terminal;

import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@JsonTypeName("yakuake")
@Builder
@Jacksonized
public class YakuakeTerminalType implements ExternalApplicationType.PathApplication, TrackableTerminalType {

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://apps.kde.org/en-gb/yakuake/";
    }

    @Override
    public boolean useColoredTitle() {
        return false;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        ExecutableLookup.isInLocalPathOrThrow("Yakuake", "yakuake");
        var qdbus = getQdbusExecutable();

        var toggle = CommandBuilder.of()
                .add(qdbus, "org.kde.yakuake", "/yakuake/window", "org.kde.yakuake.toggleWindowState");
        LocalShell.getShell().command(toggle).execute();

        var newTab =
                CommandBuilder.of().add(qdbus, "org.kde.yakuake", "/yakuake/sessions", "org.kde.yakuake.addSession");
        var sessionId = LocalShell.getShell().command(newTab).readStdoutOrThrow().strip();

        var renameTab = CommandBuilder.of()
                .add(qdbus, "org.kde.yakuake", "/yakuake/tabs", "setTabTitle", sessionId)
                .addLiteral(configuration.getColoredTitle());
        LocalShell.getShell().command(renameTab).execute();

        // Session and terminal ids are counted separately and diverge once any session has been split
        var terminalIds = CommandBuilder.of()
                .add(qdbus, "org.kde.yakuake", "/yakuake/sessions", "terminalIdsForSessionId", sessionId);
        var terminalId = LocalShell.getShell()
                .command(terminalIds)
                .readStdoutOrThrow()
                .strip()
                .split(",")[0];

        var run = CommandBuilder.of()
                .add(qdbus, "org.kde.yakuake", "/yakuake/sessions", "runCommandInTerminal", terminalId)
                .addFile(configuration.single().getScriptFile());
        LocalShell.getShell().command(run).execute();
    }

    private static String getQdbusExecutable() throws Exception {
        // Qt6 distributions only put a renamed binary on the PATH, e.g. qdbus6 on Arch and Debian, qdbus-qt6 on Fedora
        for (var name : List.of("qdbus", "qdbus6", "qdbus-qt6")) {
            if (ExecutableLookup.isInLocalPath(name)) {
                return name;
            }
        }

        ExecutableLookup.isInLocalPathOrThrow("qdbus", "qdbus");
        return "qdbus";
    }

    @Override
    public String getExecutable() {
        return "yakuake";
    }

    @Override
    public boolean detach() {
        return false;
    }
}
