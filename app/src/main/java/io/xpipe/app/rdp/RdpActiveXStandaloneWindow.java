package io.xpipe.app.rdp;

import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.util.User32Ex;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

// Only used on the host thread
final class RdpActiveXStandaloneWindow {

    private static final int WM_SETICON = 0x0080;
    private static final int WINDOWED_STYLE = WinUser.WS_OVERLAPPEDWINDOW | WinUser.WS_CLIPCHILDREN;
    private static final int FULL_SCREEN_STYLE = WinUser.WS_POPUP | WinUser.WS_CLIPCHILDREN;

    @Getter
    private final RdpActiveXWindowSettings settings;

    private final List<WinDef.HICON> icons = new ArrayList<>();
    private WinDef.HWND window;

    // The window goes full screen itself. Otherwise the control would open a second window for it, which minimizes on
    // its own and leaves this one behind
    @Getter
    private boolean fullScreen;

    // Not set if the window started in full screen without any stored bounds and was not moved to another screen
    private WinDef.RECT windowedBounds;

    // The bounds that the window opened with or that were stored last. They are only stored once the user changes them,
    // as the stored ones would otherwise move further with each window that opens at an offset
    private WinDef.RECT knownBounds;

    // The screen that the window covers in full screen, unless it covers multiple ones
    private WinDef.RECT coveredScreen;

    // The size of the client area that the session starts with
    @Getter
    private int width;

    @Getter
    private int height;

    private double scale = 1.0;

    RdpActiveXStandaloneWindow(RdpActiveXWindowSettings settings) {
        this.settings = settings;
        this.fullScreen = settings.isFullScreen();
    }

    WinDef.HWND create(String windowClass, WinDef.HINSTANCE instance) {
        var stored = getStoredBounds();
        WinDef.RECT area;
        if (!fullScreen) {
            area = stored != null ? stored : getPlacementArea();
        } else if (stored != null && !settings.isMultimon()) {
            // The screen that the last window was on
            area = RdpActiveXMonitors.getScreenBounds(stored);
        } else {
            area = getFullScreenBounds();
        }
        window = User32.INSTANCE.CreateWindowEx(
                0,
                windowClass,
                settings.getTitle(),
                fullScreen ? FULL_SCREEN_STYLE : WINDOWED_STYLE,
                area.left,
                area.top,
                area.right - area.left,
                area.bottom - area.top,
                null,
                null,
                instance,
                null);
        if (window == null) {
            return null;
        }

        if (fullScreen) {
            scale = getDpi() / 96.0;
            width = area.right - area.left;
            height = area.bottom - area.top;
            windowedBounds = stored;
            knownBounds = stored;
            coveredScreen = area;
        } else {
            if (stored != null) {
                scale = getDpi() / 96.0;
                updateClientSize();
            } else {
                centerWindowed(area);
            }
            offsetFromOthers(windowClass);
            knownBounds = getWindowBounds();
        }
        setIcon();
        return window;
    }

    // Takes over a window that was docked at the screen bounds until now. It keeps its size if possible
    void adopt(String windowClass, WinDef.HWND docked, WinDef.RECT dockedBounds) {
        window = docked;

        // Otherwise the window would not be shown in the taskbar
        User32.INSTANCE.SetWindowLong(window, User32.GWL_EXSTYLE, 0);
        User32.INSTANCE.SetWindowLong(window, User32.GWL_STYLE, WINDOWED_STYLE);
        User32Ex.INSTANCE.SetWindowText(window, settings.getTitle());

        // The window has to be on the screen already, as its DPI is only known then
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                dockedBounds.left,
                dockedBounds.top,
                dockedBounds.right - dockedBounds.left,
                dockedBounds.bottom - dockedBounds.top,
                WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE | WinUser.SWP_FRAMECHANGED);
        scale = getDpi() / 96.0;

        var work = RdpActiveXMonitors.getWorkArea(window);
        User32Ex.INSTANCE.AdjustWindowRectExForDpi(dockedBounds, WINDOWED_STYLE, false, 0, getDpi());
        var outerWidth = dockedBounds.right - dockedBounds.left;
        var outerHeight = dockedBounds.bottom - dockedBounds.top;
        // Otherwise the window would cover the dock completely
        var offset = (int) Math.round(32 * scale);
        var left = dockedBounds.left + offset;
        var top = dockedBounds.top + offset;
        // E.g. if the dock was maximized
        if (outerWidth > (work.right - work.left) * 9 / 10 || outerHeight > (work.bottom - work.top) * 9 / 10) {
            var bounds = getDefaultBounds(work);
            outerWidth = bounds.right - bounds.left;
            outerHeight = bounds.bottom - bounds.top;
            left = bounds.left;
            top = bounds.top;
        }
        // The default size can still be too large with the frame, e.g. for 1080p at 300%
        outerWidth = Math.min(outerWidth, work.right - work.left);
        outerHeight = Math.min(outerHeight, work.bottom - work.top);
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                Math.clamp(left, work.left, work.right - outerWidth),
                Math.clamp(top, work.top, work.bottom - outerHeight),
                outerWidth,
                outerHeight,
                WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
        updateClientSize();
        offsetFromOthers(windowClass);
        knownBounds = getWindowBounds();
        setIcon();
    }

    void saveState() {
        var stored = RdpActiveXWindowState.load();
        var state = stored != null ? stored.toBuilder() : RdpActiveXWindowState.builder();
        if (settings.isStoreFullScreen()) {
            state.fullScreen(fullScreen);
        }

        var bounds = fullScreen ? windowedBounds : isMinimized() || isMaximized() ? null : getWindowBounds();
        if (bounds != null && !sameBounds(bounds, knownBounds)) {
            knownBounds = bounds;
            state.x(bounds.left)
                    .y(bounds.top)
                    .width(bounds.right - bounds.left)
                    .height(bounds.bottom - bounds.top);
        }

        var updated = state.build();
        if (!updated.equals(stored)) {
            updated.save();
        }
    }

    // A full screen window can be moved to another screen, e.g. with the keyboard. The windowed bounds follow it, so
    // that it stays on that screen when it leaves full screen and the next window opens on it as well
    void onMoved() {
        if (!fullScreen || settings.isMultimon() || isMinimized()) {
            return;
        }

        var screen = RdpActiveXMonitors.getScreenBounds(window);
        if (sameBounds(screen, coveredScreen)) {
            return;
        }

        coveredScreen = screen;
        // The window keeps its size when it is moved, which does not cover a screen of another size
        if (!sameBounds(getWindowBounds(), screen)) {
            place(FULL_SCREEN_STYLE, screen);
        }

        var work = RdpActiveXMonitors.getWorkArea(window);
        if (windowedBounds == null) {
            windowedBounds = getDefaultBounds(work);
            saveState();
            return;
        }

        var previous = RdpActiveXMonitors.getScreenBounds(windowedBounds);
        if (previous != null && sameBounds(screen, previous)) {
            return;
        }

        var boundsWidth = Math.min(windowedBounds.right - windowedBounds.left, work.right - work.left);
        var boundsHeight = Math.min(windowedBounds.bottom - windowedBounds.top, work.bottom - work.top);
        var left = previous != null ? windowedBounds.left - previous.left + screen.left : work.left;
        var top = previous != null ? windowedBounds.top - previous.top + screen.top : work.top;
        var moved = new WinDef.RECT();
        moved.left = Math.max(work.left, Math.min(left, work.right - boundsWidth));
        moved.top = Math.max(work.top, Math.min(top, work.bottom - boundsHeight));
        moved.right = moved.left + boundsWidth;
        moved.bottom = moved.top + boundsHeight;
        windowedBounds = moved;
        saveState();
    }

    // A minimized window does not report its actual bounds
    private boolean isMinimized() {
        return (User32.INSTANCE.GetWindowLong(window, User32.GWL_STYLE) & WinUser.WS_MINIMIZE) != 0;
    }

    // Only until the window switches to full screen
    private boolean isMaximized() {
        return (User32.INSTANCE.GetWindowLong(window, User32.GWL_STYLE) & WinUser.WS_MAXIMIZE) != 0;
    }

    void show() {
        User32.INSTANCE.ShowWindow(window, WinUser.SW_SHOWNORMAL);
        User32.INSTANCE.SetForegroundWindow(window);
    }

    void dispose() {
        icons.forEach(User32.INSTANCE::DestroyIcon);
    }

    int getSessionScale() {
        return settings.isFollowDpi() ? AppDisplayScale.roundToRdpScalePercent(scale) : 100;
    }

    // Returns whether the mode has changed
    boolean setFullScreen(boolean value) {
        if (value == fullScreen) {
            return false;
        }

        // A minimized or maximized window does not report its windowed bounds. Restored before the mode changes, as
        // the window would otherwise be treated as a full screen one that was moved
        WinDef.RECT maximizedScreen = null;
        if (value && (isMinimized() || isMaximized())) {
            // A window that was maximized by snapping it to another screen is restored to the screen it came from,
            // while a minimized one is only on a screen once it is restored
            if (isMaximized()) {
                maximizedScreen = getFullScreenBounds();
            }
            User32.INSTANCE.ShowWindow(window, WinUser.SW_RESTORE);
        }

        fullScreen = value;
        if (value) {
            windowedBounds = new WinDef.RECT();
            User32.INSTANCE.GetWindowRect(window, windowedBounds);
            coveredScreen = maximizedScreen != null ? maximizedScreen : getFullScreenBounds();
            place(FULL_SCREEN_STYLE, coveredScreen);
        } else if (windowedBounds != null) {
            place(WINDOWED_STYLE, windowedBounds);
        } else {
            // The screen that the window is on, which is not necessarily the one it was placed on anymore
            var area = RdpActiveXMonitors.getWorkArea(window);
            place(WINDOWED_STYLE, area);
            centerWindowed(area);
        }
        return true;
    }

    void onDpiChanged(WinDef.WPARAM wParam, WinDef.LPARAM lParam) {
        scale = (wParam.intValue() & 0xFFFF) / 96.0;
        // The suggested bounds would not cover the screens of a full screen window anymore
        if (fullScreen) {
            return;
        }

        var suggested = new Pointer(lParam.longValue());
        var left = suggested.getInt(0);
        var top = suggested.getInt(4);
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                left,
                top,
                suggested.getInt(8) - left,
                suggested.getInt(12) - top,
                WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
    }

    private void place(int style, WinDef.RECT bounds) {
        User32.INSTANCE.SetWindowLong(window, User32.GWL_STYLE, style | WinUser.WS_VISIBLE);
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                bounds.left,
                bounds.top,
                bounds.right - bounds.left,
                bounds.bottom - bounds.top,
                WinUser.SWP_NOZORDER | WinUser.SWP_FRAMECHANGED);
    }

    private WinDef.RECT getPlacementArea() {
        return RdpActiveXMonitors.getWorkArea(settings.getPlacementWindow());
    }

    private WinDef.RECT getFullScreenBounds() {
        return settings.isMultimon()
                ? RdpActiveXMonitors.getBounds(settings.getSelectedMonitors())
                : RdpActiveXMonitors.getScreenBounds(window != null ? window : settings.getPlacementWindow());
    }

    // Null if there are none or the window would not be reachable on the current screens with them
    private WinDef.RECT getStoredBounds() {
        var state = RdpActiveXWindowState.load();
        if (state == null || state.getWidth() <= 0 || state.getHeight() <= 0) {
            return null;
        }

        var bounds = new WinDef.RECT();
        bounds.left = state.getX();
        bounds.top = state.getY();
        bounds.right = state.getX() + state.getWidth();
        bounds.bottom = state.getY() + state.getHeight();
        var work = RdpActiveXMonitors.getWorkArea(bounds);
        if (work == null) {
            return null;
        }

        var visibleWidth = Math.min(bounds.right, work.right) - Math.max(bounds.left, work.left);
        var titleBarVisible = bounds.top >= work.top - 10 && bounds.top <= work.bottom - 50;
        return visibleWidth >= 100 && titleBarVisible ? bounds : null;
    }

    private WinDef.RECT getWindowBounds() {
        var bounds = new WinDef.RECT();
        User32.INSTANCE.GetWindowRect(window, bounds);
        return bounds;
    }

    private static boolean sameBounds(WinDef.RECT a, WinDef.RECT b) {
        return b != null && a.left == b.left && a.top == b.top && a.right == b.right && a.bottom == b.bottom;
    }

    // Otherwise the window would cover another one that opened with the same bounds completely
    private void offsetFromOthers(String windowClass) {
        var bounds = getWindowBounds();
        var left = bounds.left;
        var top = bounds.top;
        var offset = (int) Math.round(32 * scale);
        var work = RdpActiveXMonitors.getWorkArea(window);
        for (var i = 0; i < 10 && isPositionTaken(windowClass, left, top); i++) {
            // The title bar has to stay reachable
            if (left + offset > work.right - 100 || top + offset > work.bottom - 50) {
                break;
            }

            left += offset;
            top += offset;
        }
        if (left == bounds.left) {
            return;
        }

        User32.INSTANCE.SetWindowPos(
                window, null, left, top, 0, 0, WinUser.SWP_NOSIZE | WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
        // The larger part of the window can be on another screen now
        scale = getDpi() / 96.0;
    }

    private boolean isPositionTaken(String windowClass, int left, int top) {
        WinDef.HWND other = null;
        while ((other = User32.INSTANCE.FindWindowEx(null, other, windowClass, null)) != null) {
            if (other.equals(window) || !User32.INSTANCE.IsWindowVisible(other)) {
                continue;
            }

            var bounds = new WinDef.RECT();
            User32.INSTANCE.GetWindowRect(other, bounds);
            if (bounds.left == left && bounds.top == top) {
                return true;
            }
        }
        return false;
    }

    private int getDpi() {
        var dpi = User32Ex.INSTANCE.GetDpiForWindow(window);
        return dpi > 0 ? dpi : 96;
    }

    // The window has to be on the screen of the area already, as its DPI is only known then
    private void centerWindowed(WinDef.RECT area) {
        scale = getDpi() / 96.0;
        var bounds = getDefaultBounds(area);
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                bounds.left,
                bounds.top,
                bounds.right - bounds.left,
                bounds.bottom - bounds.top,
                WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
        updateClientSize();
    }

    // The outer bounds of a windowed window of the default size, centered in the area
    private WinDef.RECT getDefaultBounds(WinDef.RECT area) {
        var dpi = getDpi();
        var areaWidth = area.right - area.left;
        var areaHeight = area.bottom - area.top;
        var outer = new WinDef.RECT();
        outer.right = Math.min((int) Math.round(1280 * dpi / 96.0), areaWidth * 9 / 10);
        outer.bottom = Math.min((int) Math.round(800 * dpi / 96.0), areaHeight * 9 / 10);
        User32Ex.INSTANCE.AdjustWindowRectExForDpi(outer, WINDOWED_STYLE, false, 0, dpi);
        var outerWidth = outer.right - outer.left;
        var outerHeight = outer.bottom - outer.top;

        var bounds = new WinDef.RECT();
        bounds.left = area.left + (areaWidth - outerWidth) / 2;
        bounds.top = area.top + (areaHeight - outerHeight) / 2;
        bounds.right = bounds.left + outerWidth;
        bounds.bottom = bounds.top + outerHeight;
        return bounds;
    }

    private void updateClientSize() {
        var client = new WinDef.RECT();
        User32.INSTANCE.GetClientRect(window, client);
        width = client.right;
        height = client.bottom;
    }

    // The executable has the XPipe icon outside of development
    private void setIcon() {
        var executable = ProcessHandle.current().info().command();
        if (executable.isEmpty()) {
            return;
        }

        var large = new WinDef.HICON[1];
        var small = new WinDef.HICON[1];
        Shell32.INSTANCE.ExtractIconEx(executable.get(), 0, large, small, 1);
        setIcon(WinUser.ICON_BIG, large[0]);
        setIcon(WinUser.ICON_SMALL, small[0]);
    }

    private void setIcon(int type, WinDef.HICON icon) {
        if (icon == null) {
            return;
        }

        icons.add(icon);
        User32.INSTANCE.SendMessage(
                window,
                WM_SETICON,
                new WinDef.WPARAM(type),
                new WinDef.LPARAM(Pointer.nativeValue(icon.getPointer())));
    }
}
