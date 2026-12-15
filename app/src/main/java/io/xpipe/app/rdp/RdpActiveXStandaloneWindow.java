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

    // Not set if the window started in full screen
    private WinDef.RECT windowedBounds;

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
        var area = fullScreen ? getFullScreenBounds() : getPlacementArea();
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
        } else {
            centerWindowed(area);
        }
        setIcon();
        return window;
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

        fullScreen = value;
        if (value) {
            windowedBounds = new WinDef.RECT();
            User32.INSTANCE.GetWindowRect(window, windowedBounds);
            place(FULL_SCREEN_STYLE, getFullScreenBounds());
        } else if (windowedBounds != null) {
            place(WINDOWED_STYLE, windowedBounds);
        } else {
            var area = getPlacementArea();
            place(WINDOWED_STYLE, area);
            centerWindowed(area);
        }
        return true;
    }

    void onDpiChanged(WinDef.WPARAM wParam, WinDef.LPARAM lParam) {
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
        scale = (wParam.intValue() & 0xFFFF) / 96.0;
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

    private int getDpi() {
        var dpi = User32Ex.INSTANCE.GetDpiForWindow(window);
        return dpi > 0 ? dpi : 96;
    }

    // The window has to be on the screen of the area already, as its DPI is only known then
    private void centerWindowed(WinDef.RECT area) {
        var dpi = getDpi();
        scale = dpi / 96.0;
        var areaWidth = area.right - area.left;
        var areaHeight = area.bottom - area.top;
        width = Math.min((int) Math.round(1280 * scale), areaWidth * 9 / 10);
        height = Math.min((int) Math.round(800 * scale), areaHeight * 9 / 10);

        var outer = new WinDef.RECT();
        outer.right = width;
        outer.bottom = height;
        User32Ex.INSTANCE.AdjustWindowRectExForDpi(outer, WINDOWED_STYLE, false, 0, dpi);
        var outerWidth = outer.right - outer.left;
        var outerHeight = outer.bottom - outer.top;
        User32.INSTANCE.SetWindowPos(
                window,
                null,
                area.left + (areaWidth - outerWidth) / 2,
                area.top + (areaHeight - outerHeight) / 2,
                outerWidth,
                outerHeight,
                WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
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
