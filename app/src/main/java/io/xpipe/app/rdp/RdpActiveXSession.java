package io.xpipe.app.rdp;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.util.RdpConfig;
import io.xpipe.app.util.User32Ex;

import com.sun.jna.platform.win32.COM.COMInvokeException;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

// Only used on the host thread
final class RdpActiveXSession implements RdpActiveXEvents.Listener {

    private static final long TIMER_RESIZE = 1;
    private static final long TIMER_POLL = 2;
    private static final long TIMER_REMOTE_SIZE = 3;
    private static final int MAX_RESIZE_FAILURES = 5;

    private final RdpActiveXHost host;
    private final RdpActiveXControl control;
    private final List<Runnable> pendingPrograms = new ArrayList<>();
    private RdpActiveXEvents events;
    private boolean started;
    private long startedAt;
    private long seenAt;
    private long connectedAt;
    private int sentWidth;
    private int sentHeight;
    private int resizeFailures;
    private int scale;
    private boolean fixedResolution;
    private long loginFallbackNanos;
    private boolean showWhenConnected;
    private boolean pollFailureReported;
    // In a window of the control, which it only opens for a docked session
    private boolean controlFullScreen;
    private boolean multimon;
    private boolean resizeFailureReported;
    private int remoteWidth;
    private int remoteHeight;
    private boolean remoteSizeReported;

    RdpActiveXSession(RdpActiveXHost host, RdpActiveXControl control) {
        this.host = host;
        this.control = control;
        try {
            events = RdpActiveXEvents.advise(control.getPointer(), this);
        } catch (Throwable t) {
            RdpActiveXHost.report(ErrorEventFactory.fromThrowable("Unable to listen for RDP ActiveX events", t)
                    .omit());
            markLoggedIn();
        }
    }

    void connect(RdpActiveXConnectionSettings s) {
        var window = host.getWindowSettings();
        sentWidth = toSessionWidth(host.getWidth());
        sentHeight = toSessionHeight(host.getHeight());
        remoteWidth = sentWidth;
        remoteHeight = sentHeight;
        scale = host.getScale();
        multimon = window != null && window.isMultimon();
        // The basic Hyper-V console has a fixed resolution determined by the guest, so it can only be scaled
        var pcb = s.getPreconnectionBlob();
        fixedResolution = pcb != null && !pcb.contains("EnhancedMode=1");
        if (!fixedResolution && !multimon && !s.isRemoteApp()) {
            applyConfiguredResolution(s.getOptions());
        }
        // Hyper-V consoles don't fire the login event. Otherwise, the server can also show its own logon screen, e.g.
        // after a wrong password without NLA
        loginFallbackNanos = TimeUnit.SECONDS.toNanos(pcb != null ? 5 : 15);
        // Without a password, the user has to log in on the logon screen of the server
        showWhenConnected = s.getPassword() == null && !s.isRemoteApp();

        control.connect(s, sentWidth, sentHeight, scale, window);
        started = true;
        startedAt = System.nanoTime();
        User32Ex.INSTANCE.SetTimer(host.getWindow(), TIMER_POLL, 500, null);
    }

    // Like mstsc, the session still follows the window size unless it is scaled or not resized dynamically, as
    // saved .rdp files always contain a resolution
    private void applyConfiguredResolution(RdpConfig options) {
        var width = getOption(options, "desktopwidth");
        var height = getOption(options, "desktopheight");
        if (width <= 0 || height <= 0) {
            return;
        }

        if (getOption(options, "smart sizing") != 1 && getOption(options, "dynamic resolution") != 0) {
            return;
        }

        sentWidth = toSessionWidth(width);
        sentHeight = toSessionHeight(height);
        remoteWidth = sentWidth;
        remoteHeight = sentHeight;
        fixedResolution = true;
        host.layout();
    }

    private static int getOption(RdpConfig options, String key) {
        if (options == null) {
            return -1;
        }

        try {
            return options.get(key)
                    .map(v -> Integer.parseInt(v.getValue().strip()))
                    .orElse(-1);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // Programs can only be started in a logged in session
    void startProgram(String program, String arguments) {
        Runnable start = () -> {
            try {
                control.startProgram(program, arguments);
            } catch (Throwable t) {
                RdpActiveXHost.report(
                        ErrorEventFactory.fromThrowable("Unable to start RemoteApp program " + program, t));
            }
        };
        if (host.isLoggedIn()) {
            start.run();
        } else {
            pendingPrograms.add(start);
        }
    }

    void setScale(int percent) {
        if (percent == scale) {
            return;
        }

        scale = percent;
        // Forces an update even if the size is unchanged
        sentWidth = 0;
        scheduleResize(200);
    }

    void setFullScreen(boolean value) {
        try {
            // A spanned desktop already has the size of the window
            control.setFullScreen(value, !(value && multimon));
        } catch (Throwable t) {
            RdpActiveXHost.report(
                    ErrorEventFactory.fromThrowable("Unable to switch full screen mode", t).omit());
        }
    }

    void onResize() {
        if (started) {
            // An early resize can use up all attempts before the display channel is ready
            resizeFailures = 0;
            scheduleResize(200);
        }
    }

    void onTimer(long id) {
        if (id == TIMER_RESIZE) {
            User32Ex.INSTANCE.KillTimer(host.getWindow(), TIMER_RESIZE);
            updateDisplay();
        } else if (id == TIMER_POLL) {
            pollConnectionState();
        } else if (id == TIMER_REMOTE_SIZE) {
            User32Ex.INSTANCE.KillTimer(host.getWindow(), TIMER_REMOTE_SIZE);
            // In case the control does not report the applied resolution
            if (!remoteSizeReported) {
                setRemoteSize(sentWidth, sentHeight);
            }
        }
    }

    boolean isControlFullScreen() {
        return controlFullScreen;
    }

    boolean isFixedResolution() {
        return fixedResolution;
    }

    int getRemoteWidth() {
        return remoteWidth;
    }

    int getRemoteHeight() {
        return remoteHeight;
    }

    private void setRemoteSize(int width, int height) {
        if (width <= 0 || height <= 0 || (width == remoteWidth && height == remoteHeight)) {
            return;
        }

        remoteWidth = width;
        remoteHeight = height;
        host.layout();
    }

    void disconnect() {
        try {
            if (started && !control.isDisconnected()) {
                control.disconnect();
            }
        } catch (Throwable t) {
            RdpActiveXHost.report(ErrorEventFactory.fromThrowable("Unable to disconnect RDP session cleanly", t)
                    .omit());
        }
        started = false;
    }

    void release() {
        if (events != null) {
            events.unadvise();
        }
    }

    @Override
    public void onLoginComplete() {
        markLoggedIn();
    }

    @Override
    public void onDisconnected(int reason) {
        // 0 to 3 are no information and disconnects by the local or remote side, which are not errors
        if (reason > 3) {
            String description;
            try {
                description = control.getErrorDescription(reason);
            } catch (Throwable t) {
                description = null;
            }
            RdpActiveXHost.report(ErrorEventFactory.fromMessage("Remote desktop connection failed: "
                            + (description != null && !description.isBlank() ? description : "Error code " + reason))
                    .expected());
        }
        host.close();
    }

    @Override
    public void onRemoteDesktopSizeChange(int width, int height) {
        remoteSizeReported = true;
        setRemoteSize(width, height);
    }

    @Override
    public void onEnterFullScreen() {
        controlFullScreen = host.getWindowSettings() == null;
        host.setUndocked(controlFullScreen);
        onResize();
    }

    @Override
    public void onLeaveFullScreen() {
        controlFullScreen = false;
        host.setUndocked(false);
        host.redraw();
        onResize();
    }

    @Override
    public void onRequestGoFullScreen() {
        host.setFullScreen(true);
    }

    @Override
    public void onRequestLeaveFullScreen() {
        host.setFullScreen(false);
    }

    @Override
    public void onRequestContainerMinimize() {
        // Async, as the root window is the dock window of the platform thread when docked
        User32Ex.INSTANCE.ShowWindowAsync(
                User32.INSTANCE.GetAncestor(host.getWindow(), WinUser.GA_ROOT), WinUser.SW_MINIMIZE);
    }

    @Override
    public void onRemoteProgramResult(String program, int result) {
        if (result == 0) {
            return;
        }

        var reason = switch (result) {
            case 1 -> "The remote session is locked";
            case 3 -> "The program is not in the list of allowed RemoteApp programs of the server";
            case 4 -> "The network path to the program was denied";
            case 5 -> "The program file was not found";
            case 7 -> "The session is currently displaying the secure desktop";
            default -> "Error code " + result;
        };
        RdpActiveXHost.report(ErrorEventFactory.fromMessage("Unable to launch RemoteApp program " + program + ": " + reason)
                .expected());
    }

    private void markLoggedIn() {
        if (host.isLoggedIn()) {
            return;
        }

        host.markLoggedIn();
        pendingPrograms.forEach(Runnable::run);
        pendingPrograms.clear();
    }

    // The display control channel rejects odd widths
    private static int toSessionWidth(int width) {
        return Math.clamp(width, 200, 8192) & ~1;
    }

    private static int toSessionHeight(int height) {
        return Math.clamp(height, 200, 8192);
    }

    private void scheduleResize(int delay) {
        User32Ex.INSTANCE.SetTimer(host.getWindow(), TIMER_RESIZE, delay, null);
    }

    private void updateDisplay() {
        if (!started || fixedResolution || resizeFailures >= MAX_RESIZE_FAILURES) {
            return;
        }

        // Restoring the window triggers another update
        if (host.isMinimized()) {
            return;
        }

        try {
            if (!host.isLoggedIn() || !control.isConnected()) {
                scheduleResize(1000);
                return;
            }

            var rect = new WinDef.RECT();
            if (controlFullScreen) {
                rect = RdpActiveXMonitors.getScreenBounds(host.getWindow());
            } else {
                User32.INSTANCE.GetClientRect(host.getWindow(), rect);
            }
            var w = toSessionWidth(rect.right - rect.left);
            var h = toSessionHeight(rect.bottom - rect.top);
            if (w == sentWidth && h == sentHeight) {
                return;
            }

            if (multimon && host.isFullScreen()) {
                // A single size would replace the layout of the monitors. In a normal window, the session is a
                // single screen of the size of the window instead, so the layout has to be restored afterwards
                control.syncDisplay();
            } else {
                control.updateDisplay(w, h, scale);
            }
            TrackEvent.trace("Requested RDP session resolution " + w + "x" + h);
            sentWidth = w;
            sentHeight = h;
            resizeFailures = 0;
            remoteSizeReported = false;
            User32Ex.INSTANCE.SetTimer(host.getWindow(), TIMER_REMOTE_SIZE, 3000, null);
        } catch (Throwable t) {
            // Fails until the display channel is ready a few seconds after login, and on the Hyper-V lock screen
            resizeFailures++;
            var code = t instanceof COMInvokeException e && e.getScode() != null
                    ? " (" + Integer.toHexString(e.getScode()) + ")"
                    : "";
            TrackEvent.trace(
                    "RDP session resolution update failed (attempt " + resizeFailures + "): " + t + code);
            if (resizeFailures < MAX_RESIZE_FAILURES) {
                scheduleResize(4000);
            } else if (!resizeFailureReported) {
                resizeFailureReported = true;
                RdpActiveXHost.report(ErrorEventFactory.fromThrowable(
                                "Unable to change the resolution of the RDP session", t)
                        .expected()
                        .omit());
            }
        }
    }

    private void pollConnectionState() {
        if (!started) {
            return;
        }

        try {
            var now = System.nanoTime();
            if (!control.isDisconnected()) {
                if (seenAt == 0) {
                    seenAt = now;
                }
                if (control.isConnected()) {
                    if (connectedAt == 0) {
                        connectedAt = now;
                    }
                    if (showWhenConnected || now - connectedAt > loginFallbackNanos) {
                        markLoggedIn();
                    }
                }
            } else if (seenAt != 0) {
                // Also reports as disconnected during an automatic reconnect, the event only fires once that fails
                if (events == null) {
                    host.close();
                }
            } else if (now - startedAt > TimeUnit.SECONDS.toNanos(60)) {
                host.close();
            }
        } catch (Throwable t) {
            // Polled frequently, so only report it once
            if (!pollFailureReported) {
                pollFailureReported = true;
                RdpActiveXHost.report(ErrorEventFactory.fromThrowable("Unable to query RDP connection state", t)
                        .omit());
            }
        }
    }
}
