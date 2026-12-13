package io.xpipe.app.util;

import io.xpipe.app.core.AppSystemInfo;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public sealed interface ElevatedOperation {

    static List<Class<?>> getClasses() {
        var l = new ArrayList<Class<?>>();
        l.add(StopService.class);
        l.add(InstallWireguardTunnel.class);
        l.add(UninstallWireguardTunnel.class);
        l.add(SetWireguardTunnelManualStart.class);
        l.add(ShowWireguardInterfaces.class);
        return l;
    }

    void validate();

    List<String> buildCommand();

    default boolean isOutputSensitive() {
        return false;
    }

    private static Path systemExecutable(String name) {
        // Don't rely on the PATH as it can contain user-writable directories
        return AppSystemInfo.ofWindows().getSystemRoot().resolve("System32").resolve(name);
    }

    static Path wireguardExecutable(String name) {
        // Don't rely on the PATH as it can contain user-writable directories
        return AppSystemInfo.ofWindows().getProgramFiles().resolve("WireGuard").resolve(name);
    }

    @JsonTypeName("stopService")
    @Value
    @Jacksonized
    @Builder
    class StopService implements ElevatedOperation {

        private static final Set<String> ALLOWED = Set.of("ssh-agent");

        @NonNull
        String name;

        @Override
        public void validate() {
            if (!ALLOWED.contains(name)) {
                throw new IllegalArgumentException("Stopping service " + name + " is not allowed");
            }
        }

        @Override
        public List<String> buildCommand() {
            return List.of(systemExecutable("sc.exe").toString(), "stop", name);
        }
    }

    @JsonTypeName("installWireguardTunnel")
    @Value
    @Jacksonized
    @Builder
    class InstallWireguardTunnel implements ElevatedOperation {

        @NonNull
        String configFile;

        @Override
        public void validate() {
            var path = Path.of(configFile);
            if (!path.isAbsolute()) {
                throw new IllegalArgumentException("Config file path " + configFile + " is not absolute");
            }

            var fileName = path.getFileName().toString();
            if (!fileName.endsWith(".conf")
                    || !fileName.substring(0, fileName.length() - 5).matches("[a-zA-Z0-9_=+.-]{1,32}")) {
                throw new IllegalArgumentException("Invalid WireGuard config file name " + fileName);
            }

            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("Config file " + configFile + " is not a regular file");
            }
        }

        @Override
        public List<String> buildCommand() {
            return List.of(wireguardExecutable("wireguard.exe").toString(), "/installtunnelservice", configFile);
        }
    }

    @JsonTypeName("uninstallWireguardTunnel")
    @Value
    @Jacksonized
    @Builder
    class UninstallWireguardTunnel implements ElevatedOperation {

        @NonNull
        String name;

        @Override
        public void validate() {
            if (!name.matches("[a-zA-Z0-9_=+.-]{1,32}")) {
                throw new IllegalArgumentException("Invalid WireGuard tunnel name " + name);
            }
        }

        @Override
        public List<String> buildCommand() {
            return List.of(wireguardExecutable("wireguard.exe").toString(), "/uninstalltunnelservice", name);
        }
    }

    @JsonTypeName("setWireguardTunnelManualStart")
    @Value
    @Jacksonized
    @Builder
    class SetWireguardTunnelManualStart implements ElevatedOperation {

        @NonNull
        String name;

        @Override
        public void validate() {
            if (!name.matches("[a-zA-Z0-9_=+.-]{1,32}")) {
                throw new IllegalArgumentException("Invalid WireGuard tunnel name " + name);
            }
        }

        @Override
        public List<String> buildCommand() {
            // Tunnel services are installed with automatic start, which would bring them up again on boot
            return List.of(systemExecutable("sc.exe").toString(), "config", "WireGuardTunnel$" + name, "start=", "demand");
        }
    }

    @JsonTypeName("showWireguardInterfaces")
    @Value
    @Jacksonized
    @Builder
    class ShowWireguardInterfaces implements ElevatedOperation {

        @Override
        public void validate() {}

        @Override
        public List<String> buildCommand() {
            return List.of(wireguardExecutable("wg.exe").toString(), "show", "all", "dump");
        }

        @Override
        public boolean isOutputSensitive() {
            // The dump contains the private keys
            return true;
        }
    }
}
