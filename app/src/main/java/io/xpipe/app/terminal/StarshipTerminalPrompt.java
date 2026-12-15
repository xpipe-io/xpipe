package io.xpipe.app.terminal;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.*;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.GithubReleaseDownloader;
import io.xpipe.app.util.OsType;

import javafx.beans.property.Property;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.util.ArrayList;
import java.util.List;

@Getter
@SuperBuilder
@ToString
@Jacksonized
@JsonTypeName("starship")
public class StarshipTerminalPrompt extends ConfigFileTerminalPrompt {

    @Override
    public void checkValidInstall(ShellControl sc) throws Exception {
        if (sc.getOsType() != OsType.WINDOWS) {
            var dir = getBinaryDirectory(sc);
            var file = dir.join("starship");
            if (sc.view().fileExists(file)) {
                var executable = sc.command(
                                CommandBuilder.of().add("test", "-x").addFile(file))
                        .executeAndCheck();
                if (!executable) {
                    throw ErrorEventFactory.expected(
                            new IllegalStateException("This system's /tmp file system is protected via a noexec flag. "
                                    + "The starship prompt won't be able to be used from there. "
                                    + "XPipe can use run starship by installing it into /usr/bin with root permissions. "
                                    + "See https://starship.rs/#quick-install"));
                }
            }
        }
    }

    @SuppressWarnings("unused")
    public static OptionsBuilder createOptions(Property<StarshipTerminalPrompt> p) {
        return createOptions(
                p, s -> StarshipTerminalPrompt.builder().configuration(s).build());
    }

    @SuppressWarnings("unused")
    public static StarshipTerminalPrompt createDefault() {
        return StarshipTerminalPrompt.builder().configuration("""
                                                              # Get editor completions based on the config schema
                                                              "$schema" = 'https://starship.rs/config-schema.json'

                                                              # Inserts a blank line between shell prompts
                                                              add_newline = true

                                                              # Replace the '❯' symbol in the prompt with '➜'
                                                              [character] # The name of the module we are configuring is 'character'
                                                              success_symbol = '[➜](bold green)' # The 'success_symbol' segment is being set to '➜' with the color 'bold green'

                                                              # Disable the package module, hiding it from the prompt completely
                                                              [package]
                                                              disabled = true
                                                              """).build();
    }

    @Override
    protected String getConfigFileExtension() {
        return "toml";
    }

    @Override
    protected ShellScript setupTerminalCommand(ShellControl shellControl, FilePath config) throws Exception {
        var lines = new ArrayList<String>();
        var dialect = shellControl.getOriginalShellDialect();
        if (config != null) {
            lines.add(dialect.getSetEnvironmentVariableCommand("STARSHIP_CONFIG", config.toString()));
        }
        if (dialect == ShellDialects.CMD) {
            var configDir = getConfigurationDirectory(shellControl);
            shellControl.view().mkdir(configDir);
            var configFile = configDir.join("starship.lua");
            if (!shellControl.view().fileExists(configFile)) {
                shellControl.view().writeTextFile(configFile, "load(io.popen('starship init cmd'):read(\"*a\"))()");
            }

            lines.add(dialect.addToPathVariableCommand(
                    List.of(ClinkHelper.getTargetDir(shellControl).toString()), false));
            lines.add("call clink inject --quiet --profile \"" + configDir + "\"");
        } else {
            String runLine;
            if (ShellDialects.isPowershell(dialect)) {
                runLine = "Invoke-Expression (&starship init powershell)";
            } else if (dialect == ShellDialects.FISH) {
                runLine = "starship init fish | source";
            } else {
                runLine = "eval \"$(starship init " + dialect.getId() + ")\"";
            }
            lines.add(runLine);
        }
        return ShellScript.lines(lines);
    }

    @Override
    public String getDocsLink() {
        return "https://starship.rs/guide/";
    }

    @Override
    public String getId() {
        return "starship";
    }

    @Override
    public void checkCanInstall(ShellControl sc) throws Exception {
        if (sc.getOsType() != OsType.WINDOWS) {
            ExecutableLookup.isInPathOrThrow(sc, "curl");
        }
    }

    @Override
    public boolean checkIfInstalled(ShellControl sc) throws Exception {
        if (sc.getOriginalShellDialect() == ShellDialects.CMD && !ClinkHelper.checkIfInstalled(sc)) {
            return false;
        }

        if (sc.view().findProgram("starship").isPresent()) {
            return true;
        }

        var extension = sc.getOsType() == OsType.WINDOWS ? ".exe" : "";
        return sc.view().fileExists(getBinaryDirectory(sc).join("starship" + extension));
    }

    @Override
    public void install(ShellControl sc) throws Exception {
        if (sc.getOriginalShellDialect() == ShellDialects.CMD) {
            ClinkHelper.install(sc);
        }

        var dir = getBinaryDirectory(sc);
        sc.view().mkdir(dir);
        if (sc.getOsType() == OsType.WINDOWS) {
            var arch = sc.view().getRecognizedArch().equals("x86_64") ? "x86_64" : "aarch64";
            var file = GithubReleaseDownloader.getDownloadTempFile(
                    "starship/starship",
                    "starship-" + arch + "-pc-windows-msvc.zip",
                    s -> s.equals("starship-" + arch + "-pc-windows-msvc.zip"));
            try (var fs = FileSystems.newFileSystem(file)) {
                var exeFile = fs.getPath("starship.exe");
                sc.view().transferLocalFile(exeFile, dir.join("starship.exe"));
            }
        } else {
            var out = sc.command(
                            "curl -sS --connect-timeout 10 https://starship.rs/install.sh | sh /dev/stdin -y --bin-dir \""
                                    + dir + "\"")
                    .readStdoutAndStderr();
            // The exit code is the one of sh, which also succeeds if curl failed and passed it an empty script
            if (!sc.view().fileExists(dir.join("starship"))) {
                var err = out[1].strip();
                throw ErrorEventFactory.expected(
                        new IOException("Starship installation failed" + (!err.isEmpty() ? ": " + err : "")));
            }
        }
    }

    @Override
    public List<ShellDialect> getSupportedDialects() {
        return List.of(
                ShellDialects.BASH,
                ShellDialects.ZSH,
                ShellDialects.FISH,
                ShellDialects.CMD,
                ShellDialects.POWERSHELL,
                ShellDialects.POWERSHELL_CORE);
    }
}
