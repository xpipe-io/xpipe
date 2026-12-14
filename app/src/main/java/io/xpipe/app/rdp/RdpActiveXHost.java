package io.xpipe.app.rdp;

import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.issue.ErrorEvent;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.util.User32Ex;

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
    private static final int WM_SETICON = 0x0080;
    private static final int WM_DPICHANGED = 0x02E0;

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
    // Only set for a standalone window, otherwise the window is docked or not shown at all
    private final String title;
    private final WinDef.HWND placementWindow;
    private final boolean followDpi;
    // The control only spans multiple monitors in container handled full screen, where the window has to cover them
    private final boolean spanAllMonitors;

    // A standalone window determines its size from the DPI of its screen
    @Getter
    private volatile int width;

    @Getter
    private volatile int height;

    @Getter
    private volatile double windowScale = 1.0;

    @Getter
    private volatile boolean closed;

    @Getter
    private volatile WinDef.HWND window;

    @Getter
    private volatile boolean loggedIn;

    private volatile boolean abandoned;

    @Setter
    private volatile Runnable loginListener;

    // Only touched on the host thread
    private WinDef.HWND axWindow;
    private RdpActiveXControl control;
    private RdpActiveXSession session;
    private final List<WinDef.HICON> icons = new ArrayList<>();

    private RdpActiveXHost(
            Path library,
            int width,
            int height,
            String title,
            WinDef.HWND placementWindow,
            boolean followDpi,
            boolean spanAllMonitors) {
        this.library = library;
        this.width = width;
        this.height = height;
        this.title = title;
        this.placementWindow = placementWindow;
        this.followDpi = followDpi;
        this.spanAllMonitors = spanAllMonitors;
    }

    public static RdpActiveXHost create(Path library, int width, int height) throws Exception {
        return start(new RdpActiveXHost(library, width, height, null, null, false, false));
    }

    // Opens on the screen of the placement window, or as a borderless window covering all screens
    public static RdpActiveXHost createStandalone(
            Path library, String title, WinDef.HWND placementWindow, boolean followDpi, boolean spanAllMonitors)
            throws Exception {
        return start(
                new RdpActiveXHost(library, 1280, 800, title, placementWindow, followDpi, spanAllMonitors));
    }

    private static RdpActiveXHost start(RdpActiveXHost host) throws Exception {
        var thread = new Thread(host::run, "rdp-activex-host");
        thread.setDaemon(true);
        thread.start();
        try {
            host.await(host.ready, 15);
        } catch (TimeoutException e) {
            // The host thread might still finish creating the control later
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
        await(done, 30);
    }

    public boolean startRemoteProgram(String program, String arguments) {
        return post(() -> session.startProgram(program, arguments));
    }

    public void setScale(int percent) {
        post(() -> session.setScale(percent));
    }

    public void focus() {
        post(() -> User32.INSTANCE.SetFocus(axWindow));
    }

    public void close() {
        var w = window;
        if (w != null && !closed) {
            User32.INSTANCE.PostMessage(w, WinUser.WM_CLOSE, null, null);
        }
    }

    public void attach(WinDef.HWND parent) {
        if (parent.equals(User32.INSTANCE.GetAncestor(window, WinUser.GA_PARENT))) {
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

    public void setScreenBounds(int x, int y, int w, int h) {
        var point = new WinDef.POINT(x, y);
        var parent = User32.INSTANCE.GetAncestor(window, WinUser.GA_PARENT);
        if (parent != null) {
            User32Ex.INSTANCE.ScreenToClient(parent, point);
        }
        // Async, as the call would otherwise wait for the host thread while the caller holds the dock lock
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                point.x,
                point.y,
                w,
                h,
                WinUser.SWP_NOACTIVATE | WinUser.SWP_NOZORDER | WinUser.SWP_ASYNCWINDOWPOS);
    }

    public void setVisible(boolean visible) {
        User32Ex.INSTANCE.ShowWindowAsync(window, visible ? WinUser.SW_SHOWNA : WinUser.SW_HIDE);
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
            var host = title != null
                    ? createStandaloneWindow(instance)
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

            axWindow = User32.INSTANCE.CreateWindowEx(
                    0,
                    "AtlAxWin",
                    null,
                    WinUser.WS_CHILD | WinUser.WS_VISIBLE | WinUser.WS_CLIPSIBLINGS,
                    0,
                    0,
                    width,
                    height,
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

            if (title != null) {
                User32.INSTANCE.ShowWindow(host, WinUser.SW_SHOWNORMAL);
                User32.INSTANCE.SetForegroundWindow(host);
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
            icons.forEach(User32.INSTANCE::DestroyIcon);
        }
    }

    private WinDef.HWND createStandaloneWindow(WinDef.HINSTANCE instance) {
        if (spanAllMonitors) {
            return createSpanningWindow(instance);
        }

        var style = WinUser.WS_OVERLAPPEDWINDOW | WinUser.WS_CLIPCHILDREN;
        var info = new WinUser.MONITORINFO();
        User32.INSTANCE.GetMonitorInfo(
                User32.INSTANCE.MonitorFromWindow(placementWindow, WinUser.MONITOR_DEFAULTTOPRIMARY), info);
        var area = info.rcWork;
        var hwnd = User32.INSTANCE.CreateWindowEx(
                0, HOST_CLASS, title, style, area.left, area.top, width, height, null, null, instance, null);
        if (hwnd == null) {
            return null;
        }

        // The DPI is only known once the window is on the screen
        var dpi = User32Ex.INSTANCE.GetDpiForWindow(hwnd);
        if (dpi <= 0) {
            dpi = 96;
        }
        windowScale = dpi / 96.0;
        var areaWidth = area.right - area.left;
        var areaHeight = area.bottom - area.top;
        width = Math.min((int) Math.round(width * windowScale), areaWidth * 9 / 10);
        height = Math.min((int) Math.round(height * windowScale), areaHeight * 9 / 10);

        var outer = new WinDef.RECT();
        outer.right = width;
        outer.bottom = height;
        User32Ex.INSTANCE.AdjustWindowRectExForDpi(outer, style, false, 0, dpi);
        var outerWidth = outer.right - outer.left;
        var outerHeight = outer.bottom - outer.top;
        User32.INSTANCE.SetWindowPos(
                hwnd,
                null,
                area.left + (areaWidth - outerWidth) / 2,
                area.top + (areaHeight - outerHeight) / 2,
                outerWidth,
                outerHeight,
                WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
        setIcon(hwnd);
        return hwnd;
    }

    private WinDef.HWND createSpanningWindow(WinDef.HINSTANCE instance) {
        width = User32.INSTANCE.GetSystemMetrics(WinUser.SM_CXVIRTUALSCREEN);
        height = User32.INSTANCE.GetSystemMetrics(WinUser.SM_CYVIRTUALSCREEN);
        var hwnd = User32.INSTANCE.CreateWindowEx(
                0,
                HOST_CLASS,
                title,
                WinUser.WS_POPUP | WinUser.WS_CLIPCHILDREN,
                User32.INSTANCE.GetSystemMetrics(WinUser.SM_XVIRTUALSCREEN),
                User32.INSTANCE.GetSystemMetrics(WinUser.SM_YVIRTUALSCREEN),
                width,
                height,
                null,
                null,
                instance,
                null);
        if (hwnd == null) {
            return null;
        }

        var dpi = User32Ex.INSTANCE.GetDpiForWindow(hwnd);
        windowScale = dpi > 0 ? dpi / 96.0 : 1.0;
        setIcon(hwnd);
        return hwnd;
    }

    // The executable has the XPipe icon outside of development
    private void setIcon(WinDef.HWND hwnd) {
        var executable = ProcessHandle.current().info().command();
        if (executable.isEmpty()) {
            return;
        }

        var large = new WinDef.HICON[1];
        var small = new WinDef.HICON[1];
        Shell32.INSTANCE.ExtractIconEx(executable.get(), 0, large, small, 1);
        if (large[0] != null) {
            icons.add(large[0]);
            User32.INSTANCE.SendMessage(
                    hwnd,
                    WM_SETICON,
                    new WinDef.WPARAM(WinUser.ICON_BIG),
                    new WinDef.LPARAM(Pointer.nativeValue(large[0].getPointer())));
        }
        if (small[0] != null) {
            icons.add(small[0]);
            User32.INSTANCE.SendMessage(
                    hwnd,
                    WM_SETICON,
                    new WinDef.WPARAM(WinUser.ICON_SMALL),
                    new WinDef.LPARAM(Pointer.nativeValue(small[0].getPointer())));
        }
    }

    private void onDpiChanged(WinDef.HWND hwnd, WinDef.WPARAM wParam, WinDef.LPARAM lParam) {
        var suggested = new Pointer(lParam.longValue());
        var left = suggested.getInt(0);
        var top = suggested.getInt(4);
        User32.INSTANCE.SetWindowPos(
                hwnd,
                null,
                left,
                top,
                suggested.getInt(8) - left,
                suggested.getInt(12) - top,
                WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
        windowScale = (wParam.intValue() & 0xFFFF) / 96.0;
        if (followDpi && session != null) {
            session.setScale(AppDisplayScale.roundToRdpScalePercent(windowScale));
        }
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
                case WinUser.WM_SIZE -> host.onSize(hwnd);
                case WinUser.WM_SYSCOMMAND -> {
                    // Like mstsc, maximizing switches to full screen
                    if (host.title != null
                            && host.session != null
                            && (wParam.intValue() & 0xFFF0) == WinUser.SC_MAXIMIZE) {
                        host.session.setFullScreen(true);
                        return new WinDef.LRESULT(0);
                    }
                }
                case WM_DPICHANGED -> {
                    // The suggested bounds would shrink a spanning window to a single screen
                    if (host.title != null && !host.spanAllMonitors) {
                        host.onDpiChanged(hwnd, wParam, lParam);
                        return new WinDef.LRESULT(0);
                    }
                }
                case WM_SETFOCUS -> {
                    User32.INSTANCE.SetFocus(host.axWindow);
                    return new WinDef.LRESULT(0);
                }
                case WM_TIMER -> {
                    host.session.onTimer(wParam.longValue());
                    return new WinDef.LRESULT(0);
                }
                case WinUser.WM_CLOSE -> {
                    host.disconnect();
                    User32.INSTANCE.DestroyWindow(hwnd);
                    return new WinDef.LRESULT(0);
                }
                case WinUser.WM_DESTROY -> {
                    // Destroying the parent window destroys this one without a prior WM_CLOSE
                    host.disconnect();
                    host.closed = true;
                    User32.INSTANCE.PostQuitMessage(0);
                    // Wake up the pump in case the quit message is consumed by a nested loop
                    User32.INSTANCE.PostThreadMessage(Kernel32.INSTANCE.GetCurrentThreadId(), WM_APP + 1, null, null);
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

    private void onSize(WinDef.HWND hwnd) {
        if (axWindow == null) {
            return;
        }

        layout();
        if (session != null) {
            session.onResize();
        }
    }

    // Until the session has the size of the window, its desktop is shown centered at its actual size and only scaled
    // down if it does not fit, instead of being stretched
    void layout() {
        if (axWindow == null) {
            return;
        }

        var rect = new WinDef.RECT();
        User32.INSTANCE.GetClientRect(window, rect);
        var width = rect.right - rect.left;
        var height = rect.bottom - rect.top;
        var remoteWidth = session != null ? session.getRemoteWidth() : 0;
        var remoteHeight = session != null ? session.getRemoteHeight() : 0;
        if (remoteWidth <= 0 || remoteHeight <= 0) {
            User32.INSTANCE.MoveWindow(axWindow, 0, 0, width, height, true);
            return;
        }

        var fit = Math.min((double) width / remoteWidth, (double) height / remoteHeight);
        // A fixed resolution never changes to the window size, so it can only be scaled to fit
        var factor = session.isFixedResolution() ? fit : Math.min(1.0, fit);
        var shownWidth = (int) Math.round(remoteWidth * factor);
        var shownHeight = (int) Math.round(remoteHeight * factor);
        User32.INSTANCE.MoveWindow(
                axWindow, (width - shownWidth) / 2, (height - shownHeight) / 2, shownWidth, shownHeight, true);
    }

    private void release() {
        try {
            if (session != null) {
                session.release();
            }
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
