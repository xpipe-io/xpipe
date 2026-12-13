package io.xpipe.app.rdp;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.ClipboardHelper;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.RdpConfig;
import io.xpipe.app.util.ThreadHelper;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;

@JsonTypeName("krdc")
@Value
@Jacksonized
@Builder
public class KrdcRdpClient implements ExternalApplicationType.LinuxApplication, ExternalRdpClient {

    @Override
    public void launch(RdpLaunchConfig configuration) throws Exception {
        // Krdc does not support RemoteApps
        if (configuration.isRemoteApp()) {
            var freerdp = new FreeRdpClient(null);
            if (freerdp.isAvailable()) {
                freerdp.launch(configuration);
                return;
            }
        }

        RdpConfig c = configuration.getConfig();
        // Krdc reads a plaintext password entry from .rdp files and adds it to the connection url.
        // Its parser splits each line at every ':' and keeps only the third part,
        // and the url decodes '%' escapes, so passwords containing these can't be passed this way
        var password = configuration.getPassword();
        var hasPassword = password != null
                && !password.getSecretValue().contains(":")
                && !password.getSecretValue().contains("%");
        if (password != null && !hasPassword) {
            ClipboardHelper.copyPassword(password, false);
        }
        if (hasPassword) {
            c = c.overlay(Map.of(
                    "password", new RdpConfig.TypedValue("s", configuration.getPassword().getSecretValue())));
        }

        var file = writeRdpConfigFile(c);
        launch(CommandBuilder.of().addFile(file.toString()));

        // Krdc is detached, so we don't know when it has read the file.
        // Don't keep the plaintext password around longer than necessary
        if (hasPassword) {
            ThreadHelper.runAsync(() -> {
                ThreadHelper.sleep(10000);
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    ErrorEventFactory.fromThrowable(e).omit().handle();
                }
            });
        }
    }

    @Override
    public boolean supportsPasswordPassing() {
        return true;
    }

    @Override
    public String getWebsite() {
        return "https://apps.kde.org/krdc/";
    }

    @Override
    public String getExecutable() {
        return "krdc";
    }

    @Override
    public boolean supportsAdditionalRdpOptions() {
        return true;
    }

    @Override
    public boolean detach() {
        return true;
    }

    @Override
    public String getFlatpakId() {
        return "org.kde.krdc";
    }
}
