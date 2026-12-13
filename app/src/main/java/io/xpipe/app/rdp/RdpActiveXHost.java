package io.xpipe.app.rdp;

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
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.*;

public final class RdpActiveXHost {

    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WM_SETFOCUS = 0x0007;
    private static final int WM_TIMER = 0x0113;
    private static final int WM_APP = 0x8000;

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
    private final int initialWidth;
    private final int initialHeight;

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

    private RdpActiveXHost(Path library, int width, int height) {
        this.library = library;
        this.initialWidth = width;
        this.initialHeight = height;
    }

    public static RdpActiveXHost create(Path library, int width, int height) throws Exception {
        var host = new RdpActiveXHost(library, width, height);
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
            var host = User32.INSTANCE.CreateWindowEx(
                    WS_EX_TOOLWINDOW,
                    HOST_CLASS,
                    "XPipe RDP",
                    WinUser.WS_POPUP | WinUser.WS_CLIPCHILDREN,
                    0,
                    0,
                    initialWidth,
                    initialHeight,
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
                    initialWidth,
                    initialHeight,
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

        var rect = new WinDef.RECT();
        User32.INSTANCE.GetClientRect(hwnd, rect);
        User32.INSTANCE.MoveWindow(axWindow, 0, 0, rect.right - rect.left, rect.bottom - rect.top, true);
        if (session != null) {
            session.onResize();
        }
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
