package io.xpipe.app.rdp;

import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.util.RdpConfig;
import io.xpipe.app.util.SecretValue;

import lombok.Builder;
import lombok.Value;

import java.util.Optional;
import java.util.UUID;

@Value
@Builder(toBuilder = true)
public class RdpLaunchConfig {
    String title;
    String host;
    int port;
    DataStoreEntry entry;
    RdpConfig config;
    UUID storeId;
    String username;
    // Without an appended MFA code, which is different for every launch
    String baseUsername;
    SecretValue password;
    RdpLaunchConfigGateway gateway;
    // Null to use the one of the client
    RdpDisplayMode displayMode;

    // IPv6 addresses need brackets so that their colons are not mistaken for the port separator
    public String getBracketedHost() {
        return host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    // Composite usernames of PAM proxies like login[domain\\user@host] contain a backslash that is not a domain
    // separator. These have to be passed as is
    private boolean hasDomain() {
        return username.matches("[\\p{L}\\p{N}_.-]+\\\\.+");
    }

    public Optional<String> getDomain() {
        var domain = hasDomain() ? username.split("\\\\", 2)[0] : null;
        return Optional.ofNullable(domain);
    }

    public String getUsernameWithoutDomain() {
        if (hasDomain()) {
            return username.split("\\\\", 2)[1];
        } else {
            return username;
        }
    }

    public boolean isRemoteApp() {
        return config.get("remoteapplicationprogram").isPresent();
    }
}
