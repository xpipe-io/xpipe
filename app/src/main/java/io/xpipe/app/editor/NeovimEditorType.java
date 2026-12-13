package io.xpipe.app.editor;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.terminal.TerminalExitBehavior;
import io.xpipe.app.terminal.TerminalLaunch;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

public interface NeovimEditorType extends ExternalEditorType {

    @JsonTypeName("neovim")
    @Builder
    @Jacksonized
    class Windows implements ExternalEditorType.WindowsType, NeovimEditorType {

        @Override
        public boolean detach() {
            return false;
        }

        @Override
        public String getExecutable() {
            return "nvim";
        }

        @Override
        public String getWebsite() {
            return "https://neovim.io/";
        }

        @Override
        public Optional<Path> determineInstallation() {
            var programFiles = AppSystemInfo.ofWindows()
                    .getProgramFiles()
                    .resolve("Neovim", "bin")
                    .resolve("nvim.exe");
            if (Files.exists(programFiles)) {
                return Optional.of(programFiles);
            }
            return Optional.empty();
        }

        @Override
        public void launch(Path file) throws Exception {
            TerminalLaunch.builder()
                    .title(file.toString())
                    .localScript(sc -> new ShellScript(CommandBuilder.of()
                            .addFile(findExecutable().toString())
                            .addFile(file)
                            .buildFull(sc)))
                    .logIfEnabled(false)
                    .preferTabs(false)
                    .exitBehavior(TerminalExitBehavior.pauseOnFailure())
                    .launch();
        }
    }

    @JsonTypeName("neovim")
    @Builder
    @Jacksonized
    class Linux extends ExternalEditorType.LinuxType implements NeovimEditorType {

        public Linux() {
            super("nvim", "https://neovim.io/", null);
        }

        @Override
        public void launch(Path file) throws Exception {
            ExecutableLookup.isInLocalPathOrThrow("Neovim", getExecutable());
            TerminalLaunch.builder()
                    .title(file.toString())
                    .localScript(sc -> new ShellScript(CommandBuilder.of()
                            .addFile(getExecutable())
                            .addFile(file.toString())
                            .buildFull(sc)))
                    .logIfEnabled(false)
                    .preferTabs(false)
                    .exitBehavior(TerminalExitBehavior.pauseOnFailure())
                    .launch();
        }
    }

    @JsonTypeName("neovim")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.GenericPathType implements NeovimEditorType {

        public MacOs() {
            super("nvim", false, "https://neovim.io/");
        }

        @Override
        public void launch(Path file) throws Exception {
            ExecutableLookup.isInLocalPathOrThrow("Neovim", getExecutable());
            TerminalLaunch.builder()
                    .title(file.toString())
                    .localScript(sc -> new ShellScript(CommandBuilder.of()
                            .addFile(getExecutable())
                            .addFile(file.toString())
                            .buildFull(sc)))
                    .logIfEnabled(false)
                    .preferTabs(false)
                    .exitBehavior(TerminalExitBehavior.pauseOnFailure())
                    .launch();
        }
    }
}
