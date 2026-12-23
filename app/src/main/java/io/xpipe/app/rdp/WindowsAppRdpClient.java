package io.xpipe.app.rdp;

import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.util.RdpConfig;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

import java.util.Map;

@JsonTypeName("windowsApp")
@Jacksonized
@Builder
@Getter
public class WindowsAppRdpClient implements ExternalApplicationType.MacApplication, ExternalRdpClient {

    private final boolean hidpi;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<WindowsAppRdpClient> property) {
        var hidpi = new SimpleObjectProperty<>(property.getValue().isHidpi());

        return new OptionsBuilder()
                .nameAndDescription("rdpHidpi")
                .addToggle(hidpi)
                .bind(
                        () -> {
                            return WindowsAppRdpClient.builder()
                                    .hidpi(hidpi.get())
                                    .build();
                        },
                        property);
    }

    @Override
    public void launch(RdpLaunchConfig configuration) throws Exception {
        if (!isAvailable()) {
            var ex = new IllegalStateException(getApplicationName() + " is not installed");
            ErrorEventFactory.preconfigure(
                    ErrorEventFactory.fromThrowable(ex).expected().link(getWebsite()));
            throw ex;
        }

        var optimizeHidpi = hidpi
                && AppDisplayScale.getScreenScale() >= 2.0
                && configuration.getConfig().get("ForceHiDpiOptimizations").isEmpty();
        var adjusted = optimizeHidpi
                ? configuration
                        .getConfig()
                        .overlay(Map.of("ForceHiDpiOptimizations", new RdpConfig.TypedValue("i", "1")))
                : configuration.getConfig();
        var file = writeRdpConfigFile(adjusted);
        LocalShell.getShell()
                .executeSimpleCommand(CommandBuilder.of()
                        .add("open", "-a")
                        .addQuoted("Windows App.app")
                        .addFile(file.toString()));
    }

    @Override
    public boolean supportsPasswordPassing() {
        return false;
    }

    @Override
    public boolean supportsAdditionalRdpOptions() {
        return true;
    }

    @Override
    public String getWebsite() {
        return "https://learn.microsoft.com/en-us/windows-app/get-started-connect-devices-desktops-apps?tabs=windows-avd%2Cwindows-w365%2Cwindows"
                + "-devbox%2Cmacos-rds%2Cmacos-pc&pivots=remote-pc";
    }

    @Override
    public String getApplicationName() {
        return "Windows App";
    }

    @Override
    public boolean supportsRemoteApps() {
        return true;
    }
}
