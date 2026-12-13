package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellDialects;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("qTerminal")
@Builder
@Jacksonized
public class QTerminalType extends ExternalTerminalType.SimplePathType {

    public QTerminalType() {
        super("qterminal", true);
    }

    @Override
    public int getProcessHierarchyOffset() {
        return LocalShell.getDialect() == ShellDialects.BASH ? 0 : 1;
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public String getWebsite() {
        return "https://github.com/lxqt/qterminal";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of().add("-e").add(configuration.single().getDialectLaunchCommand());
    }
}
