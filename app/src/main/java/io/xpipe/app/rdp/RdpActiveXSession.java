package io.xpipe.app.rdp;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.util.User32Ex;

import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

// Only used on the host thread
final class RdpActiveXSession implements RdpActiveXEvents.Listener {

    private static final long TIMER_RESIZE = 1;
    private static final long TIMER_POLL = 2;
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
        s = s.toBuilder()
                .width(toSessionWidth(s.getWidth()))
                .height(toSessionHeight(s.getHeight()))
                .build();
        sentWidth = s.getWidth();
        sentHeight = s.getHeight();
        scale = s.getScale();
        // The basic Hyper-V console has a fixed resolution determined by the guest, so it can only be scaled
        var pcb = s.getPreconnectionBlob();
        fixedResolution = pcb != null && !pcb.contains("EnhancedMode=1");
        // Hyper-V consoles don't fire the login event. Otherwise, the server can also show its own logon screen, e.g.
        // after a wrong password without NLA
        loginFallbackNanos = TimeUnit.SECONDS.toNanos(pcb != null ? 5 : 15);
        // Without a password, the user has to log in on the logon screen of the server
        showWhenConnected = s.getPassword() == null && !s.isRemoteApp();

        control.connect(s);
        started = true;
        startedAt = System.nanoTime();
        User32Ex.INSTANCE.SetTimer(host.getWindow(), TIMER_POLL, 500, null);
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

    void onResize() {
        if (started) {
            scheduleResize(200);
        }
    }

    void onTimer(long id) {
        if (id == TIMER_RESIZE) {
            User32Ex.INSTANCE.KillTimer(host.getWindow(), TIMER_RESIZE);
            updateDisplay();
        } else if (id == TIMER_POLL) {
            pollConnectionState();
        }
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

        try {
            if (!host.isLoggedIn() || !control.isConnected()) {
                scheduleResize(1000);
                return;
            }

            var rect = new WinDef.RECT();
            User32.INSTANCE.GetClientRect(host.getWindow(), rect);
            var w = toSessionWidth(rect.right - rect.left);
            var h = toSessionHeight(rect.bottom - rect.top);
            if (w == sentWidth && h == sentHeight) {
                return;
            }

            control.updateDisplay(w, h, scale);
            TrackEvent.trace("Requested RDP session resolution " + w + "x" + h);
            sentWidth = w;
            sentHeight = h;
            resizeFailures = 0;
        } catch (Throwable t) {
            // Fails transiently until the display channel is ready after login
            resizeFailures++;
            TrackEvent.trace("RDP session resolution update failed (attempt " + resizeFailures + "): " + t);
            if (resizeFailures < MAX_RESIZE_FAILURES) {
                scheduleResize(2000);
            } else {
                RdpActiveXHost.report(ErrorEventFactory.fromThrowable(
                                "Dynamic resolution is not supported for this RDP session, falling back to smart sizing",
                                t)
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
