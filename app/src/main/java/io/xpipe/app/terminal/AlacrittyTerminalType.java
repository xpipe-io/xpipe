package io.xpipe.app.terminal;

import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

public interface AlacrittyTerminalType extends ExternalTerminalType, TrackableTerminalType {

    @Override
    default TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    default String getWebsite() {
        return "https://github.com/alacritty/alacritty";
    }

    @Override
    default boolean useColoredTitle() {
        return false;
    }

    @JsonTypeName("alacritty")
    @Builder
    @Jacksonized
    class Windows implements ExternalApplicationType.PathApplication, ExternalTerminalType, AlacrittyTerminalType {

        @Override
        public TerminalDockMode getDockMode() {
            return TerminalDockMode.WITH_BORDER;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            // Alacritty is bugged and will not accept arguments with spaces even if they are correctly passed/escaped
            // So this will not work when the script file has spaces
            var spaces = configuration
                    .getPanes()
                    .getFirst()
                    .getScriptFile()
                    .toString()
                    .contains(" ");
            var scriptFile = spaces
                    ? configuration.single().getScriptFile().getFileName()
                    : configuration.single().getScriptFile().toString();
            var scriptOpenCommand = configuration.single().getScriptDialect().getOpenScriptCommand(scriptFile);
            var b = CommandBuilder.of()
                    .add("alacritty")
                    .add("-t")
                    .addLiteral(configuration.getCleanTitle())
                    .add("-e")
                    .add(scriptOpenCommand);

            try (ShellControl sc = LocalShell.getShell()) {
                ExecutableLookup.isInPathOrThrow(sc, "alacritty");
                var command = sc.command(b);
                if (spaces) {
                    command.withWorkingDirectory(
                            configuration.single().getScriptFile().getParent());
                }
                command.execute();
            }
        }

        @Override
        public String getExecutable() {
            return "alacritty";
        }

        @Override
        public boolean detach() {
            return false;
        }
    }

    @JsonTypeName("alacritty")
    @Builder
    @Jacksonized
    class Linux implements ExternalApplicationType.PathApplication, AlacrittyTerminalType {

        @Override
        public String getExecutable() {
            return "alacritty";
        }

        @Override
        public boolean detach() {
            return true;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            var b = CommandBuilder.of()
                    .add("-t")
                    .addLiteral(configuration.getCleanTitle())
                    .add("-e")
                    .addFile(configuration.single().getScriptFile());
            launch(b);
        }
    }

    @JsonTypeName("alacritty")
    @Builder
    @Jacksonized
    class MacOs implements ExternalApplicationType.MacApplication, AlacrittyTerminalType {

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            LocalShell.getShell()
                    .executeSimpleCommand(CommandBuilder.of()
                            .add("open", "-a")
                            .addQuoted("Alacritty.app")
                            .add("-n", "--args", "-t")
                            .addLiteral(configuration.getCleanTitle())
                            .add("-e")
                            .addFile(configuration.single().getScriptFile()));
        }

        @Override
        public String getApplicationName() {
            return "Alacritty";
        }
    }
}
