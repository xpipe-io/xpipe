package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("terminator")
@Builder
@Jacksonized
public class TerminatorTerminalType extends ExternalTerminalType.SimplePathType {

    public TerminatorTerminalType() {
        super("terminator", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://gnome-terminator.org/";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .add("-e")
                .addFile(configuration.single().getScriptFile())
                .add("-T")
                .addLiteral(configuration.getColoredTitle())
                .addIf(configuration.isPreferTabs(), "--new-tab");
    }
}
