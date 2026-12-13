package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@JsonTypeName("xterm")
@Builder
@Jacksonized
public class XTermTerminalType extends ExternalTerminalType.MultiPathType {

    public XTermTerminalType() {
        super(true, List.of("uxterm", "xterm"));
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public String getWebsite() {
        return "https://invisible-island.net/xterm/";
    }

    @Override
    public boolean useColoredTitle() {
        return false;
    }

    @Override
    public boolean supportsUnicode() {
        return false;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .add("-title")
                .addLiteral(configuration.getColoredTitle())
                .add("-e")
                .addFile(configuration.single().getScriptFile());
    }
}
