package io.xpipe.app.rdp;

import com.sun.jna.platform.win32.WinDef;
import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class RdpActiveXWindowSettings {

    String title;

    // The window opens on the screen of this window
    WinDef.HWND placementWindow;

    // The scale of the session follows the DPI of the screen of the window
    boolean followDpi;

    boolean fullScreen;

    // Whether the full screen state of the window is remembered for the next windows. Not the case if the connection
    // sets it explicitly
    boolean storeFullScreen;

    // The session uses multiple screens, which the window covers in full screen. Only applies if it starts in full
    // screen
    boolean multimon;

    // The ids of the screens to use with multimon, of which the first one becomes the primary screen of the session.
    // Empty for all screens
    @Builder.Default
    List<Integer> selectedMonitors = List.of();
}
