package io.xpipe.app.util;

import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.rdp.RdpLaunchConfig;
import io.xpipe.app.vnc.VncLaunchConfig;

import javafx.stage.Stage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class RemminaHelper {

    public static Optional<String> encryptPassword(SecretValue password) throws Exception {
        if (password == null) {
            return Optional.empty();
        }

        try (var sc = LocalShell.getShell().start()) {
            var prefSecretBase64 = sc.command("sed -n 's/^secret=//p' ~/.config/remmina/remmina.pref")
                    .sensitive()
                    .readStdoutIfPossible();

            // Try to generate secret by running remmina once
            if (prefSecretBase64.isEmpty() || prefSecretBase64.get().isBlank()) {
                sc.command(CommandBuilder.of().add("remmina", "help")).discardAndCheckExit();
                prefSecretBase64 = sc.command("sed -n 's/^secret=//p' ~/.config/remmina/remmina.pref")
                        .sensitive()
                        .readStdoutIfPossible();
            }

            if (prefSecretBase64.isEmpty() || prefSecretBase64.get().isBlank()) {
                return Optional.empty();
            }

            var rawPassword = password.getSecretRaw();
            var toPad = 8 - (rawPassword.length % 8);
            var paddedPassword = new byte[rawPassword.length + toPad];
            System.arraycopy(rawPassword, 0, paddedPassword, 0, rawPassword.length);

            var prefSecret = Base64.getDecoder().decode(prefSecretBase64.get());
            var key = Arrays.copyOfRange(prefSecret, 0, 24);
            var iv = Arrays.copyOfRange(prefSecret, 24, prefSecret.length);

            var cipher = Cipher.getInstance("DESede/CBC/Nopadding");
            var keySpec = new SecretKeySpec(key, "DESede");
            var ivspec = new IvParameterSpec(iv);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, ivspec);
            byte[] encryptedText = cipher.doFinal(paddedPassword);
            var base64Encrypted = Base64.getEncoder().encodeToString(encryptedText);
            return Optional.ofNullable(base64Encrypted);
        }
    }

    public static Path writeRemminaRdpConfigFile(RdpLaunchConfig configuration, String options) throws Exception {
        var mainStage = AppMainWindow.get() != null ? AppMainWindow.get().getStage() : null;
        var w = mainStage != null ? Math.round(mainStage.getWidth()) : 1280;
        // Remmina's height calculation does not take the titlebar into account
        var h = (mainStage != null ? Math.round(mainStage.getHeight()) : 780) - 38;
        // Use window size as remmina's autosize is broken
        var maximize = "0"; // AppMainWindow.get().getStage().isMaximized() ? "1" : "0";
        var viewMode = getViewModeLine(mainStage);

        // Use a unique name per launch so that launches with the same title don't overwrite each other's file
        var file = AppLocalTemp.getLocalTempDataDirectory("remmina").resolve(UUID.randomUUID() + ".remmina");

        var gateway = new ArrayList<String>();
        if (configuration.getGateway() != null) {
            gateway.add("gateway_server=" + configuration.getGateway().getHost());
            if (configuration.getGateway().getUsername() != null) {
                gateway.add("gateway_username=" + configuration.getGateway().getUsernameWithoutDomain());
                if (configuration.getGateway().getDomain().isPresent()) {
                    gateway.add("gateway_domain="
                            + configuration.getGateway().getDomain().get());
                }
            }
            if (configuration.getGateway().getPassword() != null) {
                gateway.add("gateway_password="
                        + RemminaHelper.encryptPassword(
                                        configuration.getGateway().getPassword())
                                .orElse(""));
            }
        }

        var optionsString =
                options != null ? options.lines().filter(s -> !s.isBlank()).collect(Collectors.joining("\n")) : "";

        var string = """
                     [remmina]
                     protocol=RDP
                     name=%s
                     username=%s
                     domain=%s
                     server=%s
                     password=%s
                     cert_ignore=1
                     scale=2
                     window_width=%s
                     window_height=%s
                     window_maximize=%s%s%s%s
                     """.formatted(
                        configuration.getTitle(),
                        configuration.getUsernameWithoutDomain(),
                        configuration.getDomain().orElse(""),
                        configuration.getBracketedHost() + ":" + configuration.getPort(),
                        configuration.getPassword() != null
                                ? encryptPassword(configuration.getPassword()).orElse("")
                                : "",
                        w,
                        h,
                        maximize,
                        viewMode,
                        !gateway.isEmpty() ? "\n" + String.join("\n", gateway) : "",
                        !optionsString.isEmpty() ? "\n" + optionsString : "");
        Files.createDirectories(file.getParent());
        Files.writeString(file, string);
        return file;
    }

    public static Path writeRemminaVncConfigFile(VncLaunchConfig configuration, String password, String options)
            throws Exception {
        // Use a unique name per launch so that launches with the same title don't overwrite each other's file
        var file = AppLocalTemp.getLocalTempDataDirectory("remmina").resolve(UUID.randomUUID() + ".remmina");

        var mainStage = AppMainWindow.get() != null ? AppMainWindow.get().getStage() : null;
        var w = mainStage != null ? Math.round(mainStage.getWidth()) : 1280;
        // Remmina's height calculation does not take the titlebar into account
        var h = (mainStage != null ? Math.round(mainStage.getHeight()) : 780) - 38;
        // Use window size as remmina's autosize is broken
        var maximize = "0"; // AppMainWindow.get().getStage().isMaximized() ? "1" : "0";
        var viewMode = getViewModeLine(mainStage);

        var optionsString =
                options != null ? options.lines().filter(s -> !s.isBlank()).collect(Collectors.joining("\n")) : "";

        var string = """
                     [remmina]
                     protocol=VNC
                     name=%s
                     username=%s
                     server=%s
                     password=%s
                     colordepth=32
                     window_width=%s
                     window_height=%s
                     window_maximize=%s%s%s
                     """.formatted(
                        configuration.getTitle(),
                        configuration.retrieveUsername().orElse(""),
                        configuration.getBracketedHost() + ":" + configuration.getPort(),
                        password != null ? password : "",
                        w,
                        h,
                        maximize,
                        viewMode,
                        !optionsString.isEmpty() ? "\n" + optionsString : "");
        Files.createDirectories(file.getParent());
        Files.writeString(file, string);
        return file;
    }

    // Start in fullscreen if XPipe is fullscreen. 4 is the viewport fullscreen mode, which is the default fullscreen mode
    private static String getViewModeLine(Stage mainStage) {
        return mainStage != null && mainStage.isFullScreen() ? "\nviewmode=4" : "";
    }
}
