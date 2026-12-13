package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("elementaryTerminal")
@Builder
@Jacksonized
public class ElementaryTerminalType extends ExternalTerminalType.SimplePathType {

    public ElementaryTerminalType() {
        super("io.elementary.terminal", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://github.com/elementary/terminal";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .addIf(configuration.isPreferTabs(), "--new-tab")
                .add("-e")
                .addFile(configuration.single().getScriptFile());
    }
}
