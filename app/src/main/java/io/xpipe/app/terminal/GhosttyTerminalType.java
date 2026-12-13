package io.xpipe.app.terminal;

import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

public interface GhosttyTerminalType extends ExternalTerminalType, TrackableTerminalType {

    @Override
    default String getWebsite() {
        return "https://ghostty.org";
    }

    @Override
    default boolean useColoredTitle() {
        return true;
    }

    @JsonTypeName("ghostty")
    @Builder
    @Jacksonized
    class Linux implements GhosttyTerminalType, ExternalApplicationType.PathApplication {

        @Override
        public List<WebtopApp> getRequiredWebtopApps() {
            return List.of(WebtopApp.GHOSTTY);
        }

        @Override
        public TerminalOpenFormat getOpenFormat() {
            return TerminalOpenFormat.NEW_WINDOW;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            var builder =
                    CommandBuilder.of().add("-e").addFile(configuration.single().getScriptFile());
            launch(builder);
        }

        @Override
        public String getExecutable() {
            return "ghostty";
        }

        @Override
        public boolean detach() {
            return true;
        }
    }

    @JsonTypeName("ghostty")
    @Builder
    @Jacksonized
    class MacOs implements ExternalApplicationType.MacApplication, GhosttyTerminalType {

        @Override
        public TerminalOpenFormat getOpenFormat() {
            return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            CommandBuilder b = configuration.isPreferTabs()
                    ? CommandBuilder.of()
                            .add("open", "-a")
                            .addQuoted(getApplicationName())
                            .addFile(configuration.single().getScriptFile())
                    : CommandBuilder.of()
                            .add("open", "-n", "-a")
                            .addQuoted(getApplicationName())
                            .add("--args", "-e")
                            .add(configuration.single().getDialectLaunchCommand());
            LocalShell.getShell().command(b).execute();
        }

        @Override
        public String getApplicationName() {
            return "Ghostty";
        }
    }
}
