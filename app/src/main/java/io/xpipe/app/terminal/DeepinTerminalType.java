package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("deepinTerminal")
@Builder
@Jacksonized
public class DeepinTerminalType extends ExternalTerminalType.SimplePathType {

    public DeepinTerminalType() {
        super("deepin-terminal", true);
    }

    @Override
    public int getProcessHierarchyOffset() {
        return 1;
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public String getWebsite() {
        return "https://www.deepin.org/en/original/deepin-terminal/";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of().add("-C").addFile(configuration.single().getScriptFile());
    }
}
