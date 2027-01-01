package io.xpipe.app.rdp;

import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.issue.ErrorEvent;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.Rect;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.util.User32Ex;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.*;
import com.sun.jna.platform.win32.COM.COMUtils;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import lombok.Getter;
import lombok.Setter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.*;

public final class RdpActiveXHost {

    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WM_SETFOCUS = 0x0007;
    private static final int WM_TIMER = 0x0113;
    private static final int WM_APP = 0x8000;
    private static final int WM_DPICHANGED = 0x02E0;
    private static final int WM_EXITSIZEMOVE = 0x0232;
    private static final int WM_MOVE = 0x0003;

    // The session uses the lower timer ids
    private static final long TIMER_SHOW_DETACHED = 100;

    private static final String HOST_CLASS = "XPipeRdpActiveXHost";

    private static final Map<Long, RdpActiveXHost> HOSTS = new ConcurrentHashMap<>();
    private static final WinUser.WindowProc WND_PROC = RdpActiveXHost::wndProc;
    private static boolean classRegistered;

    private interface Atl extends StdCallLibrary {

        Atl INSTANCE = Native.load("atl", Atl.class, W32APIOptions.DEFAULT_OPTIONS);

        boolean AtlAxWinInit();

        int AtlAxAttachControl(Pointer control, WinDef.HWND hwnd, Pointer container);
    }

    private interface Gdi extends StdCallLibrary {

        Gdi INSTANCE = Native.load("gdi32", Gdi.class, W32APIOptions.DEFAULT_OPTIONS);

        WinDef.HBRUSH GetStockObject(int object);
    }

    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final Path library;
    private final int width;
    private final int height;
    private final int scale;

    @Getter
    private volatile boolean closed;

    @Getter
    private volatile WinDef.HWND window;

    @Getter
    private volatile boolean loggedIn;

    // Only set once the window has left the dock completely
    @Getter
    private volatile boolean detached;

    private volatile boolean abandoned;

    // Requested by the dock and applied on the host thread
    private volatile Rect screenBounds;
    private volatile boolean visible;

    @Setter
    private volatile Runnable loginListener;

    // The remaining fields are only touched on the host thread

    // Otherwise the window is docked or not shown at all. Set later for a docked window that is detached
    private RdpActiveXStandaloneWindow standalone;

    private WinDef.HWND dockParent;
    private boolean undocked;
    private WinDef.HWND axWindow;
    private RdpActiveXControl control;
    private RdpActiveXSession session;
    private boolean redrawPending;
    private boolean closing;

    private RdpActiveXHost(Path library, RdpActiveXStandaloneWindow standalone, int width, int height, int scale) {
        this.library = library;
        this.standalone = standalone;
        this.width = width;
        this.height = height;
        this.scale = scale;
    }

    // A window that is not shown until it is attached to another one
    public static RdpActiveXHost create(Path library, int width, int height, int scale) throws Exception {
        return start(new RdpActiveXHost(library, null, width, height, scale));
    }

    // A standalone window determines the size and scale of the session from its screen
    public static RdpActiveXHost createStandalone(Path library, RdpActiveXWindowSettings settings) throws Exception {
        return start(new RdpActiveXHost(library, new RdpActiveXStandaloneWindow(settings), 0, 0, 0));
    }

    private static RdpActiveXHost start(RdpActiveXHost host) throws Exception {
        var thread = new Thread(host::run, "rdp-activex-host");
        thread.setDaemon(true);
        thread.start();
        try {
            host.await(host.ready, 15);
        } catch (Exception e) {
            // The host thread might still finish creating the control later, e.g. after a timeout or an interrupt
            host.abandoned = true;
            host.close();
            throw e;
        }
        return host;
    }

    // Fails early if the host is closed in the meantime, as posted tasks are then not executed anymore
    private void await(Future<?> future, int seconds) throws Exception {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (true) {
            try {
                future.get(200, TimeUnit.MILLISECONDS);
                return;
            } catch (ExecutionException e) {
                throw e.getCause() instanceof Exception ex ? ex : e;
            } catch (TimeoutException e) {
                if (closed && !future.isDone()) {
                    throw new IllegalStateException("The remote desktop control was closed");
                }
                if (System.nanoTime() > deadline) {
                    throw e;
                }
            }
        }
    }

    // Closes the host if the connection can't be started
    public void connect(RdpActiveXConnectionSettings settings) throws Exception {
        var done = new CompletableFuture<Void>();
        post(() -> {
            try {
                session.connect(settings);
                done.complete(null);
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        try {
            await(done, 30);
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    public boolean startRemoteProgram(String program, String arguments) {
        return post(() -> session.startProgram(program, arguments));
    }

    public void setScale(int percent) {
        post(() -> session.setScale(percent));
    }

    public void focus() {
        post(() -> {
            // A container that is not docked is a top level window, which would take the foreground. It is either
            // not docked yet and hidden, or was detached since the request
            if (!isControlFullScreen() && isDocked()) {
                User32.INSTANCE.SetFocus(axWindow);
            }
        });
    }

    private boolean isDocked() {
        return (User32.INSTANCE.GetWindowLong(window, User32.GWL_STYLE) & WinUser.WS_CHILD) != 0;
    }

    // Otherwise the keyboard hook of the control stays installed and swallows all key input of the application
    private void releaseFocus() {
        var target = isDocked() ? User32.INSTANCE.GetAncestor(window, WinUser.GA_PARENT) : dockParent;
        var focus = User32Ex.INSTANCE.GetFocus();
        if (target == null || focus == null) {
            return;
        }

        if (focus.equals(window)
                || User32Ex.INSTANCE.IsChild(window, focus)
                || isDetachedInputWindow(focus)
                || isFullScreenWindow(User32.INSTANCE.GetAncestor(focus, WinUser.GA_ROOT))) {
            User32.INSTANCE.SetFocus(target);
        }
    }

    // In full screen, the session of a docked container is in a top level window of the control on this thread
    private static boolean isFullScreenWindow(WinDef.HWND root) {
        return root != null
                && User32.INSTANCE.GetWindowThreadProcessId(root, null) == Kernel32.INSTANCE.GetCurrentThreadId();
    }

    // The control moves its input window to the desktop window when the server disconnects, where it keeps the focus
    private static boolean isDetachedInputWindow(WinDef.HWND hwnd) {
        return (User32.INSTANCE.GetWindowLong(hwnd, User32.GWL_STYLE) & WinUser.WS_CHILD) != 0
                && User32.INSTANCE
                        .GetDesktopWindow()
                        .equals(User32.INSTANCE.GetAncestor(hwnd, WinUser.GA_PARENT));
    }

    // The session is shown in the full screen window of the control then. Focusing the container would activate the
    // dock window, which the control answers by activating its full screen window again
    private boolean isControlFullScreen() {
        return session != null && session.isControlFullScreen();
    }

    public void close() {
        var w = window;
        if (w != null && !closed) {
            User32.INSTANCE.PostMessage(w, WinUser.WM_CLOSE, null, null);
        }
    }

    // For a caller that destroys the dock window afterwards. That would destroy this window with it, before it has
    // handed over the focus. Must not be called on the host thread
    public void closeAndWait() {
        close();
        var w = window;
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (w != null && User32.INSTANCE.IsWindow(w) && System.nanoTime() < deadline) {
            ThreadHelper.sleep(5);
        }
    }

    // Waits for the thread of the dock window, so it must not be called with a lock that this thread needs
    public boolean detach(RdpActiveXWindowSettings settings) throws Exception {
        var done = new CompletableFuture<Boolean>();
        var posted = post(() -> {
            try {
                done.complete(applyDetach(settings));
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        if (!posted) {
            return false;
        }

        try {
            await(done, 15);
        } catch (Exception e) {
            // The session can end in the meantime
            if (closed) {
                return false;
            }
            throw e;
        }
        return done.get();
    }

    private boolean applyDetach(RdpActiveXWindowSettings settings) {
        // In full screen, the window has already left the dock
        if (standalone != null || closing || (!undocked && !isDocked())) {
            return false;
        }

        var parent = dockParent;
        var style = User32.INSTANCE.GetWindowLong(window, User32.GWL_STYLE);
        var extendedStyle = User32.INSTANCE.GetWindowLong(window, User32.GWL_EXSTYLE);
        var bounds = new WinDef.RECT();
        User32.INSTANCE.GetWindowRect(window, bounds);
        // From here on, the dock doesn't change the window anymore
        standalone = new RdpActiveXStandaloneWindow(settings);
        try {
            if (!undocked) {
                releaseFocus();
                User32.INSTANCE.ShowWindow(window, WinUser.SW_HIDE);
                User32.INSTANCE.SetParent(window, null);
            }
            dockParent = null;
            standalone.adopt(HOST_CLASS, window, bounds);
            session.setScale(standalone.getSessionScale());
            layout();
        } catch (Throwable t) {
            undoDetach(parent, style, extendedStyle);
            throw t;
        }
        // Otherwise it is shown once the session leaves full screen
        if (!undocked) {
            standalone.show();
        }
        detached = true;
        return true;
    }

    private void undoDetach(WinDef.HWND parent, int style, int extendedStyle) {
        standalone.dispose();
        standalone = null;
        User32.INSTANCE.SetWindowLong(window, User32.GWL_EXSTYLE, extendedStyle);
        User32.INSTANCE.SetWindowLong(window, User32.GWL_STYLE, style & ~WinUser.WS_VISIBLE);
        applyAttach(parent);
        // The frame of the window is only removed with this
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                0,
                0,
                0,
                0,
                WinUser.SWP_NOMOVE
                        | WinUser.SWP_NOSIZE
                        | WinUser.SWP_NOZORDER
                        | WinUser.SWP_NOACTIVATE
                        | WinUser.SWP_FRAMECHANGED);
        applyScreenBounds();
        applyVisible();
    }

    // The requests of the dock are posted, as the caller holds the dock lock. The host thread only applies them if the
    // window is still docked, and they can't interfere with a detach or a full screen change there. An async window
    // call could still arrive after the window was detached
    public void attach(WinDef.HWND parent) {
        post(() -> applyAttach(parent));
    }

    private void applyAttach(WinDef.HWND parent) {
        if (standalone != null) {
            return;
        }

        dockParent = parent;
        if (undocked || parent.equals(User32.INSTANCE.GetAncestor(window, WinUser.GA_PARENT))) {
            return;
        }

        // Otherwise the parent paints over the child
        var parentStyle = User32.INSTANCE.GetWindowLong(parent, User32.GWL_STYLE);
        if ((parentStyle & WinUser.WS_CLIPCHILDREN) == 0) {
            User32.INSTANCE.SetWindowLong(parent, User32.GWL_STYLE, parentStyle | WinUser.WS_CLIPCHILDREN);
        }

        // The style has to be changed before reparenting
        var style = User32.INSTANCE.GetWindowLong(window, User32.GWL_STYLE);
        User32.INSTANCE.SetWindowLong(
                window, User32.GWL_STYLE, (style & ~WinUser.WS_POPUP) | WinUser.WS_CHILD | WinUser.WS_CLIPSIBLINGS);
        User32.INSTANCE.SetParent(window, parent);
    }

    // The control opens its dialogs, e.g. the connection info, for the top level window of its container, even while
    // the session is shown in its own full screen window. That would bring the dock window in front of the session, so
    // the container leaves the dock for that time
    void setUndocked(boolean value) {
        if (value == undocked) {
            return;
        }

        undocked = value;
        // A detached window only has to be hidden, as it would stay behind the full screen window otherwise
        if (standalone != null) {
            if (value) {
                User32.INSTANCE.ShowWindow(window, WinUser.SW_HIDE);
            } else {
                // If the server ended the session, the window closes before that, so it doesn't appear and take the
                // focus
                User32Ex.INSTANCE.SetTimer(window, TIMER_SHOW_DETACHED, 150, null);
            }
            return;
        }

        if (value) {
            User32.INSTANCE.ShowWindow(window, WinUser.SW_HIDE);
            User32.INSTANCE.SetParent(window, null);
            var style = User32.INSTANCE.GetWindowLong(window, User32.GWL_STYLE);
            User32.INSTANCE.SetWindowLong(window, User32.GWL_STYLE, (style & ~WinUser.WS_CHILD) | WinUser.WS_POPUP);
        } else if (dockParent != null) {
            applyAttach(dockParent);
        }

        // The coordinates are kept when the parent changes, but are relative to another origin then. The window also
        // has to stay on its screen, as the session gets the size of that one in full screen
        applyScreenBounds();
        applyVisible();
    }

    private void showDetached() {
        if (!undocked && !closing) {
            standalone.show();
        }
    }

    public void setScreenBounds(int x, int y, int w, int h) {
        screenBounds = new Rect(x, y, w, h);
        post(this::applyScreenBounds);
    }

    private void applyScreenBounds() {
        var bounds = screenBounds;
        if (standalone != null || bounds == null) {
            return;
        }

        var point = new WinDef.POINT(bounds.getX(), bounds.getY());
        var parent = User32.INSTANCE.GetAncestor(window, WinUser.GA_PARENT);
        if (parent != null) {
            User32Ex.INSTANCE.ScreenToClient(parent, point);
        }
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                point.x,
                point.y,
                bounds.getW(),
                bounds.getH(),
                WinUser.SWP_NOACTIVATE | WinUser.SWP_NOZORDER);
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
        post(this::applyVisible);
    }

    private void applyVisible() {
        if (undocked || standalone != null) {
            return;
        }

        User32.INSTANCE.ShowWindow(window, visible ? WinUser.SW_SHOWNA : WinUser.SW_HIDE);
    }

    void markLoggedIn() {
        loggedIn = true;
        var l = loginListener;
        if (l != null) {
            l.run();
        }
    }

    private void run() {
        var oleInitialized = false;
        try {
            COMUtils.checkRC(Ole32.INSTANCE.OleInitialize(null));
            oleInitialized = true;

            if (!Atl.INSTANCE.AtlAxWinInit()) {
                throw new IllegalStateException("AtlAxWinInit failed");
            }

            registerClass();
            var instance = Kernel32.INSTANCE.GetModuleHandle(null);
            var host = standalone != null
                    ? standalone.create(HOST_CLASS, instance)
                    : User32.INSTANCE.CreateWindowEx(
                            WS_EX_TOOLWINDOW,
                            HOST_CLASS,
                            "XPipe RDP",
                            WinUser.WS_POPUP | WinUser.WS_CLIPCHILDREN,
                            0,
                            0,
                            width,
                            height,
                            null,
                            null,
                            instance,
                            null);
            if (host == null) {
                throw new IllegalStateException("Unable to create host window: " + Kernel32.INSTANCE.GetLastError());
            }
            HOSTS.put(Pointer.nativeValue(host.getPointer()), this);
            window = host;

            // The container fills itself white when it paints, which would cover the session until the control paints
            // again if it did not clip its children
            axWindow = User32.INSTANCE.CreateWindowEx(
                    0,
                    "AtlAxWin",
                    null,
                    WinUser.WS_CHILD | WinUser.WS_VISIBLE | WinUser.WS_CLIPSIBLINGS | WinUser.WS_CLIPCHILDREN,
                    0,
                    0,
                    getWidth(),
                    getHeight(),
                    host,
                    null,
                    instance,
                    null);
            if (axWindow == null) {
                throw new IllegalStateException(
                        "Unable to create ActiveX container: " + Kernel32.INSTANCE.GetLastError());
            }

            control = RdpActiveXControl.create(library);
            COMUtils.checkRC(
                    new WinNT.HRESULT(Atl.INSTANCE.AtlAxAttachControl(control.getPointer(), axWindow, null)));

            // The AtlAxWin container and the ATL window of the control erase their background with the white system
            // window color
            setClassBackgroundBlack(axWindow);
            var controlWindow = User32.INSTANCE.GetWindow(axWindow, new WinDef.DWORD(WinUser.GW_CHILD));
            if (controlWindow != null) {
                setClassBackgroundBlack(controlWindow);
            }

            session = new RdpActiveXSession(this, control);

            if (standalone != null) {
                standalone.show();
            }

            ready.complete(null);
            if (abandoned) {
                close();
            }
            pump();
        } catch (Throwable t) {
            ready.completeExceptionally(t);
        } finally {
            closed = true;
            release();
            var w = window;
            if (w != null) {
                HOSTS.remove(Pointer.nativeValue(w.getPointer()));
            }
            if (oleInitialized) {
                Ole32.INSTANCE.OleUninitialize();
            }
            if (standalone != null) {
                standalone.dispose();
            }
        }
    }

    // Requested from within an event of the control, which should return before its full screen state is changed
    void setFullScreen(boolean value) {
        post(() -> applyFullScreen(value));
    }

    // A docked session has no window of its own to cover the screen, so the control opens one for it. It is left again
    // with the connection bar or the shortcut of the control
    public void enterFullScreen() {
        post(() -> applyFullScreen(true));
    }

    private void applyFullScreen(boolean value) {
        if (isFullScreenHandledByControl()) {
            // The session would keep its resolution otherwise, as the one of a minimized window is not updated
            if (value && standalone != null && isMinimized()) {
                User32.INSTANCE.ShowWindow(window, WinUser.SW_RESTORE);
            }
            session.setFullScreen(value);
            return;
        }

        if (!standalone.setFullScreen(value)) {
            return;
        }

        session.setFullScreen(value);
        layout();
        standalone.saveState();
    }

    // This can't change for a detached window, as the control rejects ContainerHandledFullScreen while connected
    boolean isFullScreenHandledByControl() {
        return standalone == null || detached;
    }

    // Null if the window is not a standalone one
    RdpActiveXWindowSettings getWindowSettings() {
        return standalone != null ? standalone.getSettings() : null;
    }

    boolean isFullScreen() {
        return standalone != null && standalone.isFullScreen();
    }

    int getWidth() {
        return standalone != null ? standalone.getWidth() : width;
    }

    int getHeight() {
        return standalone != null ? standalone.getHeight() : height;
    }

    int getScale() {
        return standalone != null ? standalone.getSessionScale() : scale;
    }

    // A modal error dialog would block the message pump, and the windows sharing input state with this thread with it
    static void report(ErrorEvent.ErrorEventBuilder event) {
        var built = event.build();
        ThreadHelper.runAsync(built::handle);
    }

    // Applies to all windows of the class in this process, which for AtlAxWin are only the ones of this class
    private static void setClassBackgroundBlack(WinDef.HWND hwnd) {
        User32Ex.INSTANCE.SetClassLongPtr(hwnd, WinUser.GCLP_HBRBACKGROUND, blackBrush().getPointer());
    }

    private static WinDef.HBRUSH blackBrush() {
        // BLACK_BRUSH
        return Gdi.INSTANCE.GetStockObject(4);
    }

    private void pump() {
        var msg = new WinUser.MSG();
        // Don't rely on WM_QUIT alone, as a modal dialog loop shown by the control can swallow it
        while (!closed && User32.INSTANCE.GetMessage(msg, null, 0, 0) > 0) {
            User32.INSTANCE.TranslateMessage(msg);
            User32.INSTANCE.DispatchMessage(msg);
        }
    }

    private static synchronized void registerClass() {
        if (classRegistered) {
            return;
        }

        var wc = new WinUser.WNDCLASSEX();
        wc.lpszClassName = HOST_CLASS;
        wc.lpfnWndProc = WND_PROC;
        wc.hInstance = Kernel32.INSTANCE.GetModuleHandle(null);
        wc.hbrBackground = blackBrush();
        // Otherwise the pointer keeps its last shape in the area around the desktop, e.g. the resize arrow
        wc.hCursor = User32Ex.INSTANCE.LoadCursor(null, new Pointer(WinUser.IDC_ARROW));
        if (User32.INSTANCE.RegisterClassEx(wc).intValue() == 0) {
            throw new IllegalStateException("Unable to register window class: " + Kernel32.INSTANCE.GetLastError());
        }
        classRegistered = true;
    }

    private static WinDef.LRESULT wndProc(WinDef.HWND hwnd, int msg, WinDef.WPARAM wParam, WinDef.LPARAM lParam) {
        var host = HOSTS.get(Pointer.nativeValue(hwnd.getPointer()));
        if (host != null) {
            switch (msg) {
                case WM_APP -> {
                    host.drainTasks();
                    return new WinDef.LRESULT(0);
                }
                case WinUser.WM_SIZE -> {
                    host.onSize();
                    // Maximizing by snapping the window does not go through WM_SYSCOMMAND. The value is
                    // SIZE_MAXIMIZED, and the switch is done once the window has finished maximizing
                    if (host.standalone != null && host.session != null && wParam.intValue() == 2) {
                        host.setFullScreen(true);
                    }
                }
                case WinUser.WM_SYSCOMMAND -> {
                    // Like mstsc, maximizing switches to full screen
                    if (host.standalone != null
                            && host.session != null
                            && (wParam.intValue() & 0xFFF0) == WinUser.SC_MAXIMIZE) {
                        host.applyFullScreen(true);
                        return new WinDef.LRESULT(0);
                    }
                }
                case WM_DPICHANGED -> {
                    if (host.standalone != null) {
                        host.standalone.onDpiChanged(wParam, lParam);
                        if (host.session != null) {
                            host.session.setScale(host.standalone.getSessionScale());
                        }
                        return new WinDef.LRESULT(0);
                    }
                }
                // Not only when the window closes, as that does not happen for the ones that are open on exit
                case WM_EXITSIZEMOVE -> {
                    if (host.standalone != null) {
                        host.standalone.saveState();
                    }
                }
                case WM_MOVE -> {
                    if (host.standalone != null) {
                        host.standalone.onMoved();
                    }
                }
                case WM_SETFOCUS -> {
                    // The focus passes through this window when the focused control is destroyed
                    if (!host.closing && !host.isControlFullScreen()) {
                        User32.INSTANCE.SetFocus(host.axWindow);
                    }
                    return new WinDef.LRESULT(0);
                }
                case WM_TIMER -> {
                    if (wParam.longValue() == TIMER_SHOW_DETACHED) {
                        User32Ex.INSTANCE.KillTimer(hwnd, TIMER_SHOW_DETACHED);
                        host.showDetached();
                    } else {
                        host.session.onTimer(wParam.longValue());
                    }
                    return new WinDef.LRESULT(0);
                }
                case WinUser.WM_CLOSE -> {
                    host.closing = true;
                    host.disconnect();
                    host.releaseFocus();
                    User32.INSTANCE.DestroyWindow(hwnd);
                    return new WinDef.LRESULT(0);
                }
                case WinUser.WM_DESTROY -> {
                    host.closing = true;
                    try {
                        if (host.standalone != null) {
                            host.standalone.saveState();
                        }
                        // Destroying the parent window destroys this one without a prior WM_CLOSE
                        host.disconnect();
                    } finally {
                        // Otherwise the host thread would keep running without a window
                        host.closed = true;
                        User32.INSTANCE.PostQuitMessage(0);
                        // Wake up the pump in case the quit message is consumed by a nested loop
                        User32.INSTANCE.PostThreadMessage(
                                Kernel32.INSTANCE.GetCurrentThreadId(), WM_APP + 1, null, null);
                    }
                    return new WinDef.LRESULT(0);
                }
                default -> {}
            }
        }
        return User32.INSTANCE.DefWindowProc(hwnd, msg, wParam, lParam);
    }

    private void drainTasks() {
        Runnable r;
        while ((r = tasks.poll()) != null) {
            r.run();
        }
    }

    private boolean post(Runnable r) {
        var w = window;
        if (w == null || closed) {
            return false;
        }
        tasks.add(r);
        User32.INSTANCE.PostMessage(w, WM_APP, null, null);
        return true;
    }

    // A minimized window still reports a small client area, which is not the size the session should get
    boolean isMinimized() {
        return (User32.INSTANCE.GetWindowLong(window, User32.GWL_STYLE) & WinUser.WS_MINIMIZE) != 0;
    }

    private void onSize() {
        if (axWindow == null) {
            return;
        }

        layout();
        if (session != null) {
            session.onResize();
        }
    }

    // The control only paints what changed since its last paint and is not asked to paint when its window is moved or
    // shown again, so it would stay blank until the server sends enough updates. Done once the current change has
    // finished
    void redraw() {
        if (redrawPending) {
            return;
        }

        redrawPending = true;
        post(() -> {
            redrawPending = false;
            User32.INSTANCE.RedrawWindow(
                    window,
                    null,
                    null,
                    new WinDef.DWORD(WinUser.RDW_INVALIDATE | WinUser.RDW_ALLCHILDREN | WinUser.RDW_UPDATENOW));
        });
    }

    // Until the session has the size of the window, its desktop is shown centered at its actual size and only scaled
    // down if it does not fit, instead of being stretched
    void layout() {
        if (axWindow == null || isMinimized()) {
            return;
        }

        var rect = new WinDef.RECT();
        User32.INSTANCE.GetClientRect(window, rect);
        var width = rect.right - rect.left;
        var height = rect.bottom - rect.top;
        var shownWidth = width;
        var shownHeight = height;
        var remoteWidth = session != null ? session.getRemoteWidth() : 0;
        var remoteHeight = session != null ? session.getRemoteHeight() : 0;
        if (remoteWidth > 0 && remoteHeight > 0) {
            var fit = Math.min((double) width / remoteWidth, (double) height / remoteHeight);
            // A fixed resolution never changes to the window size, so it can only be scaled to fit
            var factor = session.isFixedResolution() ? fit : Math.min(1.0, fit);
            shownWidth = (int) Math.round(remoteWidth * factor);
            shownHeight = (int) Math.round(remoteHeight * factor);
        }
        User32.INSTANCE.MoveWindow(
                axWindow, (width - shownWidth) / 2, (height - shownHeight) / 2, shownWidth, shownHeight, true);
        redraw();
    }

    private void release() {
        try {
            if (session != null) {
                session.release();
            }
        } catch (Throwable t) {
            report(ErrorEventFactory.fromThrowable("Unable to stop listening for RDP ActiveX events", t)
                    .omit());
        }

        try {
            if (control != null) {
                control.release();
            }
        } catch (Throwable t) {
            report(ErrorEventFactory.fromThrowable("Unable to release RDP ActiveX control", t)
                    .omit());
        }
    }

    private void disconnect() {
        if (session != null) {
            session.disconnect();
        }
    }
}
