package io.xpipe.app.rdp;

import io.xpipe.app.util.RdpConfig;

import lombok.Builder;
import lombok.ToString;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class RdpActiveXConnectionSettings {

    // The title of the window that the control opens for full screen, unless the session window handles that itself
    String title;

    String host;
    int port;
    String username;
    String domain;
    @ToString.Exclude
    String password;

    // Hyper-V VM id, optionally followed by ";EnhancedMode=1"
    String preconnectionBlob;

    String gatewayHost;
    String gatewayUsername;
    String gatewayDomain;
    @ToString.Exclude
    String gatewayPassword;

    // The session hosts RemoteApp programs, which the control shows in their own windows, instead of a desktop
    boolean remoteApp;

    // The .rdp options, of which only the ones with an equivalent control property are applied
    RdpConfig options;

    // rdclientax.dll always creates a screen capture service, which fails with the legacy output it uses by default.
    // msrdc requests the new one as well
    boolean newOutputPresenter;
}
