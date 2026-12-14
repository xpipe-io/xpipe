package io.xpipe.app.rdp;

import io.xpipe.app.util.RdpConfig;

import lombok.Builder;
import lombok.ToString;
import lombok.Value;

@Value
@Builder(toBuilder = true)
public class RdpActiveXConnectionSettings {

    String host;
    int port;
    String username;
    String domain;
    @ToString.Exclude
    String password;
    int width;
    int height;

    @Builder.Default
    int scale = 100;

    // Hyper-V VM id, optionally followed by ";EnhancedMode=1"
    String preconnectionBlob;

    String gatewayHost;
    String gatewayUsername;
    String gatewayDomain;
    @ToString.Exclude
    String gatewayPassword;

    // The session hosts RemoteApp programs, which the control shows in their own windows, instead of a desktop
    boolean remoteApp;

    // Shown in the title of the full screen window
    String title;

    boolean fullScreen;

    // Only applies in full screen
    boolean multimon;

    // The .rdp options, of which only the ones with an equivalent control property are applied
    RdpConfig options;

    // rdclientax.dll always creates a screen capture service, which fails with the legacy output it uses by default.
    // msrdc requests the new one as well
    boolean newOutputPresenter;
}
