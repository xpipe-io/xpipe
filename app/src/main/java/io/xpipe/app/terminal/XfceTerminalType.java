package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("xfce")
@Builder
@Jacksonized
public class XfceTerminalType extends ExternalTerminalType.SimplePathType {

    public XfceTerminalType() {
        super("xfce4-terminal", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://docs.xfce.org/apps/terminal/start";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .addIf(configuration.isPreferTabs(), "--tab")
                .add("--title")
                .addLiteral(configuration.getColoredTitle())
                .add("--command")
                .addFile(configuration.single().getScriptFile());
    }
}
