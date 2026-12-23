package io.xpipe.app.rdp;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.comp.base.TextAreaComp;
import io.xpipe.app.core.AppInstallation;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.util.FlatpakCache;
import io.xpipe.app.util.OsType;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleStringProperty;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

@JsonTypeName("freeRdp")
@Value
@Jacksonized
@Builder
public class FreeRdpClient implements ExternalRdpClient {

    String arguments;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<FreeRdpClient> property) {
        var arguments = new SimpleStringProperty(property.getValue().getArguments());

        return new OptionsBuilder()
                .nameAndDescription("freeRdpArguments")
                .documentationLink("https://man.archlinux.org/man/extra/freerdp/xfreerdp3.1.en")
                .addComp(
                        new TextAreaComp(arguments)
                                .applyStructure(structure -> {
                                    structure.getTextArea().setPromptText("""
                          /floatbar:sticky:off,default:visible,show:always
                          /multimon
                          /monitors:0,2
                          """);
                                })
                                .maxWidth(600),
                        arguments)
                .bind(() -> FreeRdpClient.builder().arguments(arguments.get()).build(), property);
    }

    @Value
    private static class Executable {

        CommandBuilder commandBase;
        // Null if the version can't be inferred from the binary name
        Boolean v3;

        boolean isV3() throws Exception {
            if (v3 != null) {
                return v3;
            }

            var out = LocalShell.getShell()
                    .command(CommandBuilder.of().add(commandBase).add("/version"))
                    .readStdoutAndStderr();
            var matcher = Pattern.compile("FreeRDP version (\\d+)\\.").matcher(out[0] + "\n" + out[1]);
            return !matcher.find() || Integer.parseInt(matcher.group(1)) >= 3;
        }
    }

    private Executable getMacOsCommandBase() throws Exception {
        if (ExecutableLookup.isInLocalPath("sdl-freerdp")) {
            return new Executable(CommandBuilder.of().add("sdl-freerdp"), true);
        }

        if (ExecutableLookup.isInLocalPath("xfreerdp")) {
            return new Executable(CommandBuilder.of().add("xfreerdp"), null);
        }

        return null;
    }

    private Executable getFlatpakCommandBase(String command) throws Exception {
        if (OsType.ofLocal() != OsType.LINUX
                || FlatpakCache.getApp("com.freerdp.FreeRDP").isEmpty()) {
            return null;
        }

        return new Executable(FlatpakCache.getRunCommand("com.freerdp.FreeRDP", command), true);
    }

    private Executable getX11CommandBase() throws Exception {
        if (ExecutableLookup.isInLocalPath("xfreerdp3")) {
            return new Executable(CommandBuilder.of().add("xfreerdp3"), true);
        }

        // Distributions like Fedora ship v3 without the version suffix
        if (ExecutableLookup.isInLocalPath("xfreerdp")) {
            return new Executable(CommandBuilder.of().add("xfreerdp"), null);
        }

        return getFlatpakCommandBase(null);
    }

    private Executable getWaylandCommandBase() throws Exception {
        // The SDL client only exists in v3
        for (var name : List.of("sdl-freerdp3", "wlfreerdp3", "sdl-freerdp")) {
            if (ExecutableLookup.isInLocalPath(name)) {
                return new Executable(CommandBuilder.of().add(name), true);
            }
        }

        if (ExecutableLookup.isInLocalPath("wlfreerdp")) {
            return new Executable(CommandBuilder.of().add("wlfreerdp"), null);
        }

        return getFlatpakCommandBase("sdl-freerdp3");
    }

    private Executable findExecutable() throws Exception {
        var macos = OsType.ofLocal() == OsType.MACOS;
        var preferWayland =
                OsType.ofLocal() == OsType.LINUX && "wayland".equalsIgnoreCase(System.getenv("XDG_SESSION_TYPE"));
        var exec = macos ? getMacOsCommandBase() : preferWayland ? getWaylandCommandBase() : getX11CommandBase();
        if (exec == null && preferWayland) {
            exec = getX11CommandBase();
        }
        return exec;
    }

    @Override
    public boolean isAvailable() {
        try {
            return findExecutable() != null;
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
            return false;
        }
    }

    @Override
    public void launch(RdpLaunchConfig configuration) throws Exception {
        var exec = findExecutable();
        if (exec == null) {
            throw ErrorEventFactory.expected(new IllegalStateException(
                    "Unable to find a FreeRDP executable for v2 or v3 in the PATH or as a flatpak"));
        }

        var v3 = exec.isV3();
        var file = writeRdpConfigFile(configuration.getConfig());
        var pcb = configuration.getConfig().get("pcb");
        var b = CommandBuilder.of()
                .add(exec.getCommandBase())
                .addFile(file.toString())
                .add(v3 ? "/cert:ignore" : "/cert-ignore");

        // Use the XPipe window size like for remmina. FreeRDP sizes are in pixels, so we have to account for display scaling
        var size = getWindowPixelSize();
        // A Hyper-V console session without an enhanced session has a fixed resolution determined by the guest,
        // so we can only scale the framebuffer to the window size
        var fixedResolution =
                pcb.isPresent() && !pcb.get().getValue().contains("EnhancedMode=1");
        // Smart sizing and dynamic resolution are mutually exclusive
        b.add(fixedResolution ? "/smart-sizing" : "/dynamic-resolution");

        var mainStage = AppMainWindow.get() != null ? AppMainWindow.get().getStage() : null;
        if (mainStage != null && mainStage.isFullScreen()) {
            // The fullscreen size is determined by the monitor
            b.add("/f");
        } else {
            b.add("/size:" + size);
            // The SDL client ignores the window position and always centers the window
            var sdl = exec.getCommandBase().buildSimple().contains("sdl-freerdp");
            if (!sdl) {
                getWindowPosition().ifPresent(pos -> b.add("/window-position:" + pos));
            }
        }

        b.add("/network:auto").add("/compression").add("+clipboard").add("-themes");

        if (arguments != null) {
            arguments.lines().filter(s -> !s.isBlank()).forEach(s -> {
                b.add(s);
            });
        }

        b.addLiteral(argument("/v", configuration.getBracketedHost()));

        // The preconnection blob from the file alone does not enable the Hyper-V console mode
        if (pcb.isPresent()) {
            b.addLiteral(argument("/vmconnect", pcb.get().getValue()));
            b.add(argument("/port", String.valueOf(configuration.getPort())));
        }

        if (configuration.getUsername() != null) {
            b.addLiteral(argument("/u", configuration.getUsernameWithoutDomain()));

            if (configuration.getDomain().isPresent()) {
                b.addLiteral(argument("/d", configuration.getDomain().get()));
            }
        }

        if (configuration.getPassword() != null) {
            b.addLiteral(argument("/p", configuration.getPassword().getSecretValue()));
            b.sensitive();
        }

        var gateway = configuration.getGateway();
        if (gateway != null) {
            if (v3) {
                // Horrible quoting rules: https://github.com/FreeRDP/FreeRDP/issues/11396
                String s = "g:" + gateway.getHost();
                if (gateway.getUsername() != null) {
                    s += "," + gatewayArgument("u", gateway.getUsernameWithoutDomain());

                    if (gateway.getDomain().isPresent()) {
                        s += "," + gatewayArgument("d", gateway.getDomain().get());
                    }
                }
                if (gateway.getPassword() != null) {
                    s += "," + gatewayArgument("p", gateway.getPassword().getSecretValue());
                    b.sensitive();
                }
                b.addLiteral(argument("/gateway", s));
            } else {
                b.addLiteral(argument("/g", gateway.getHost()));
                if (gateway.getUsername() != null) {
                    b.addLiteral(argument("/gu", gateway.getUsername()));
                }
                if (gateway.getPassword() != null) {
                    b.addLiteral(argument("/gp", gateway.getPassword().getSecretValue()));
                    b.sensitive();
                }
            }
        }

        b.fixedEnvironment(
                "FREERDP_ASKPASS",
                AppInstallation.ofCurrent().getCliExecutablePath().toString());
        b.fixedEnvironment("ASKPASS_PREFIX", "[FreeRDP]");
        if (AppBeaconServer.get() != null) {
            AppBeaconServer.get().refreshAuthFile();
            b.fixedEnvironment("XPIPE_BEACON_PORT", "" + AppBeaconServer.get().getPort());
        }

        try (var sc = LocalShell.getShell().start()) {
            var cmd = sc.getShellDialect().launchAsync(b, true);
            sc.command(cmd).execute();
        }
    }

    private static String getWindowPixelSize() {
        var mainStage = AppMainWindow.get() != null ? AppMainWindow.get().getStage() : null;
        if (mainStage == null || mainStage.getScene() == null) {
            return "1280x780";
        }

        // The scene size does not include the native window decorations
        var scene = mainStage.getScene();
        var w = Math.round(scene.getWidth() * mainStage.getOutputScaleX());
        var h = Math.round(scene.getHeight() * mainStage.getOutputScaleY());
        if (w <= 0 || h <= 0) {
            return "1280x780";
        }
        return w + "x" + h;
    }

    // Window positions are in screen coordinates, which are not scaled
    private static Optional<String> getWindowPosition() {
        var mainStage = AppMainWindow.get() != null ? AppMainWindow.get().getStage() : null;
        if (mainStage == null) {
            return Optional.empty();
        }

        var x = Math.round(mainStage.getX());
        var y = Math.round(mainStage.getY());
        return Optional.of(x + "x" + y);
    }

    private String gatewayArgument(String key, String value) {
        var escaped = value.replace("\"", "\\\"");
        return "\"" + key + ":" + escaped + "\"";
    }

    private String argument(String key, String value) {
        return key + ":" + value;
    }

    @Override
    public boolean supportsAdditionalRdpOptions() {
        return true;
    }

    @Override
    public boolean supportsPasswordPassing() {
        return true;
    }

    @Override
    public boolean supportsHypervConnections() {
        return true;
    }

    @Override
    public String getWebsite() {
        return "https://www.freerdp.com/";
    }

    @Override
    public boolean supportsRemoteApps() {
        return true;
    }
}
