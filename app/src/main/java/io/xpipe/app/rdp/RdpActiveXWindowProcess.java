package io.xpipe.app.rdp;

import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.util.ControllableWindowProcess;
import io.xpipe.app.util.NativeWinWindowControl;
import io.xpipe.app.util.Rect;
import io.xpipe.app.util.ThreadHelper;

public class RdpActiveXWindowProcess extends ControllableWindowProcess {

    private final RdpActiveXHost host;
    private final String title;
    private final boolean followScale;
    private final NativeWinWindowControl windowControl;
    private boolean attached;
    private boolean shouldShow;

    public RdpActiveXWindowProcess(RdpActiveXHost host, String title, boolean followScale) {
        super(ProcessHandle.current());
        this.host = host;
        this.title = title;
        this.followScale = followScale;
        this.windowControl = new NativeWinWindowControl(host.getWindow());
        // The listener is called on the host thread, which may be needed by a thread holding the lock
        host.setLoginListener(() -> ThreadHelper.runAsync(this::applyVisibility));
    }

    // Only show the window once it is a child that has been positioned, otherwise it flashes at the top left. Before
    // the login, the control only shows blank frames
    private synchronized void applyVisibility() {
        host.setVisible(shouldShow && attached && lastBounds != null && host.isLoggedIn());
    }

    @Override
    public void updateScale(double scale) {
        if (followScale) {
            host.setScale(AppDisplayScale.roundToRdpScalePercent(scale));
        }
    }

    @Override
    public boolean supportsFullScreen() {
        return true;
    }

    @Override
    public void enterFullScreen() {
        host.enterFullScreen();
    }

    @Override
    public boolean supportsDetach() {
        return true;
    }

    @Override
    public boolean isDetached() {
        return host.isDetached();
    }

    // Not synchronized, as the host waits for the platform thread, which can be waiting for the lock
    @Override
    public boolean detach() throws Exception {
        return host.detach(RdpActiveXWindowSettings.builder()
                .title(title)
                .followDpi(followScale)
                .build());
    }

    @Override
    public boolean isRunning() {
        return !host.isClosed();
    }

    @Override
    public synchronized void own(NativeWinWindowControl window) {
        if (window == null) {
            return;
        }

        // The dock window gets a new handle every time it is shown again
        host.attach(window.getWindowHandle());
        attached = true;
        applyVisibility();
    }

    @Override
    public void disown() {}

    @Override
    public void removeIcon() {}

    @Override
    public synchronized void hide() {
        shouldShow = false;
        applyVisibility();
    }

    @Override
    public void restoreIcon() {}

    @Override
    public void removeStyle(boolean borders) {}

    @Override
    public void restoreStyle(boolean borders) {}

    @Override
    public synchronized void show() {
        shouldShow = true;
        applyVisibility();
    }

    @Override
    public void minimize() {
        hide();
    }

    @Override
    public void moveToFront() {}

    @Override
    public void backOfWindow(NativeWinWindowControl window) {
        hide();
    }

    @Override
    public void focus() {
        host.focus();
    }

    @Override
    public synchronized void updatePosition(Rect bounds) {
        host.setScreenBounds(bounds.getX(), bounds.getY(), bounds.getW(), bounds.getH());
        lastBounds = bounds;
        applyVisibility();
    }

    @Override
    public void close() {
        host.closeAndWait();
    }

    @Override
    public boolean isActive() {
        if (!windowControl.isVisible()) {
            return false;
        }

        var bounds = queryBounds();
        return bounds.getW() > 0 && bounds.getH() > 0;
    }

    @Override
    public boolean isDestroyed() {
        return windowControl.isDestroyed();
    }

    @Override
    public boolean isDialog() {
        return false;
    }

    @Override
    public Rect queryBounds() {
        return windowControl.getBounds();
    }

    @Override
    public Object getRawHandle() {
        return windowControl.getWindowHandle();
    }
}
