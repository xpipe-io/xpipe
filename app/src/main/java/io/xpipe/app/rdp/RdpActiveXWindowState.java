package io.xpipe.app.rdp;

import io.xpipe.app.core.AppCache;

import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

@Value
@Builder(toBuilder = true)
@Jacksonized
public class RdpActiveXWindowState {

    boolean fullScreen;

    // The outer bounds of the window when it is not in full screen, in screen pixels. Without a size if none are known
    int x;
    int y;
    int width;
    int height;

    static RdpActiveXWindowState load() {
        return AppCache.getNonNull("rdpStandaloneWindowState", RdpActiveXWindowState.class, () -> null);
    }

    void save() {
        AppCache.update("rdpStandaloneWindowState", this);
    }
}
