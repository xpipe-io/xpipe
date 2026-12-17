package io.xpipe.app.rdp;

import io.xpipe.app.util.SecretValue;

import lombok.Value;

import java.util.Optional;

@Value
public class RdpLaunchConfigGateway {

    String host;
    String username;
    SecretValue password;
    boolean reused;

    // Same check as in RdpLaunchConfig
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
}
