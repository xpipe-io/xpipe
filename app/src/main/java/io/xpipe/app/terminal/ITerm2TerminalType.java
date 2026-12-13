package io.xpipe.app.terminal;

import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("iterm2")
@Builder
@Jacksonized
public class ITerm2TerminalType implements ExternalApplicationType.MacApplication, TrackableTerminalType {

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://iterm2.com/";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        LocalShell.getShell()
                .executeSimpleCommand(CommandBuilder.of()
                        .add("open")
                        .addIf(!configuration.isPreferTabs(), "-n")
                        .add("-a")
                        .addQuoted("iTerm.app")
                        .addFile(configuration.single().getScriptFile()));
    }

    @Override
    public int getProcessHierarchyOffset() {
        return 3;
    }

    @Override
    public String getApplicationName() {
        return "iTerm";
    }
}
