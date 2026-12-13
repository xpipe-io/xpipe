package io.xpipe.app.terminal;

import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.prefs.PrefsCapabilities;
import io.xpipe.app.prefs.PrefsCapability;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.*;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

@JsonTypeName("mobaXterm")
@Builder
@Jacksonized
public class MobaXTermTerminalType implements ExternalApplicationType.WindowsType, ExternalTerminalType {

    @Override
    public PrefsCapabilities getCapabilities() {
        var caps = ExternalTerminalType.super.getCapabilities();
        var warn = PrefsCapability.of("terminalCapabilityUsernameSpacesWarning", PrefsCapability.Type.WARNING);
        var setup = PrefsCapability.of("prefsCapabilitySetupRequiredWarning", PrefsCapability.Type.WARNING);
        return PrefsCapabilities.of(AppSystemInfo.ofCurrent().getUser().contains(" ") ? warn : null, setup).append(caps);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://mobaxterm.mobatek.net/";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        SshLocalBridge.init();
        var b = SshLocalBridge.get();
        var abs = b.getIdentityKey().toAbsolutePath();
        var drivePath = "/drives/" + abs.getRoot().toString().substring(0, 1).toLowerCase(Locale.ROOT) + "/"
                + abs.getRoot().relativize(abs).toString().replaceAll("\\\\", "/");
        var winPath = b.getIdentityKey().toString().replaceAll("\\\\", "\\\\\\\\");
        var command = CommandBuilder.of()
                .add("ssh")
                .addQuoted(b.getUser() + "@localhost")
                .add("-i")
                .add("\"$(cygpath -u \"" + winPath + "\" || echo \"" + drivePath + "\")\"")
                .add("-p")
                .add("" + b.getPort());
        // Don't use local shell to build as it uses cygwin
        var rawCommand = command.buildSimple();
        var script = AppLocalTemp.getLocalTempDataDirectory().resolve("mobaxpipe.sh");
        Files.writeString(Path.of(script.toString()), "#!/usr/bin/env bash\n" + rawCommand);
        var fixedFile = script.toString().replaceAll("\\\\", "/").replaceAll("\\s", "\\\\$0");
        launch(CommandBuilder.of().add("-newtab").add(fixedFile));
    }

    @Override
    public boolean detach() {
        return false;
    }

    @Override
    public String getExecutable() {
        return "MobaXterm";
    }

    @Override
    public Optional<Path> determineInstallation() {
        try {
            var r = WindowsRegistry.local()
                    .readStringValueIfPresent(
                            WindowsRegistry.HKEY_LOCAL_MACHINE, "SOFTWARE\\Classes\\mobaxterm\\DefaultIcon");
            return r.map(Path::of);
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
            return Optional.empty();
        }
    }
}
