package io.xpipe.app.rdp;

import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.prefs.*;
import io.xpipe.app.util.*;

import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface ExternalRdpClient extends PrefsValue, PrefsCapabilityProvider {

    static List<Class<?>> getClasses() {
        var l = new ArrayList<Class<?>>();
        switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> {
                l.add(RemminaRdpClient.class);
                l.add(FreeRdpClient.class);
                l.add(KrdcRdpClient.class);
            }
            case OsType.MacOs ignored -> {
                l.add(RemoteDesktopAppRdpClient.class);
                l.add(WindowsAppRdpClient.class);
                l.add(FreeRdpClient.class);
            }
            case OsType.Windows ignored -> {
                l.add(MstscRdpClient.class);
                l.add(MsrdcRdpClient.class);
                l.add(WindowsAppMsrdcRdpClient.class);
                l.add(DevolutionsRdpClient.class);
            }
        }
        l.add(CustomRdpClient.class);
        return l;
    }

    static ExternalRdpClient getApplicationLauncher() {
        var v = AppPrefs.get().rdpClientType().getValue();
        if (OsType.ofLocal() == OsType.WINDOWS) {
            if (v != null && v.supportsRemoteApps()) {
                return v;
            }
            return MstscRdpClient.builder().useSystemDisplayScale(true).build();
        } else {
            return v;
        }
    }

    static ExternalRdpClient determineDefault(ExternalRdpClient existing) {
        // Verify that our selection is still valid
        if (existing != null && existing.isAvailable()) {
            return existing;
        }

        return switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> {
                var freeRdp = new FreeRdpClient(null);
                var remmina = new RemminaRdpClient(null);
                var krdc = new KrdcRdpClient();
                yield remmina.isAvailable()
                        ? remmina
                        : freeRdp.isAvailable() ? freeRdp : krdc.isAvailable() ? krdc : remmina;
            }
            case OsType.MacOs ignored -> {
                var remoteDesktopApp = new RemoteDesktopAppRdpClient();
                if (remoteDesktopApp.isAvailable()) {
                    yield remoteDesktopApp;
                }

                var windowsApp = WindowsAppRdpClient.builder().hidpi(true).build();
                if (windowsApp.isAvailable()) {
                    yield windowsApp;
                }

                var freeRdp = new FreeRdpClient(null);
                if (freeRdp.isAvailable()) {
                    yield freeRdp;
                }

                yield windowsApp;
            }
            case OsType.Windows ignored -> {
                yield MstscRdpClient.builder().useSystemDisplayScale(true).build();
            }
        };
    }

    @Override
    default PrefsCapabilities getCapabilities() {
        var passwords = supportsPasswordPassing();
        var options = supportsAdditionalRdpOptions();
        var hyperv = supportsHypervConnections();
        var remoteApps = supportsRemoteApps();
        return PrefsCapabilities.of(
                PrefsCapability.of("rdpCapabilityPasswordPassing", PrefsCapability.Type.of(passwords)),
                PrefsCapability.of("rdpCapabilityAdditionalOptions", PrefsCapability.Type.of(options)),
                PrefsCapability.of("rdpCapabilityRemoteApps", PrefsCapability.Type.of(remoteApps)),
                PrefsCapability.of("rdpCapabilityHyperv", PrefsCapability.Type.of(hyperv))
        );
    }

    void launch(RdpLaunchConfig configuration) throws Exception;

    boolean supportsPasswordPassing();

    default boolean supportsPasswordPrompt() {
        return true;
    }

    boolean supportsAdditionalRdpOptions();

    default boolean supportsHypervConnections() {
        return false;
    }

    default boolean supportsRemoteApps() {
        return false;
    }

    // Whether the client applies the screen mode options and can open a session in its own window
    default boolean supportsDisplayModes() {
        return false;
    }

    // A launch into an existing session does not log in again
    default boolean reusesExistingSession(RdpLaunchConfig configuration) {
        return false;
    }

    String getWebsite();

    default Path writeRdpConfigFile(RdpConfig input) throws Exception {
        // Use a unique name per launch so that launches with the same title don't overwrite each other's file
        var file = AppLocalTemp.getLocalTempDataDirectory("rdp").resolve(UUID.randomUUID() + ".rdp");
        var string = input.toString() + "\n";
        Files.createDirectories(file.getParent());
        Files.writeString(file, string);
        LocalFileTracker.deleteOnExit(file);
        return file;
    }
}
