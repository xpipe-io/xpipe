package io.xpipe.app.rdp;

import io.xpipe.app.util.User32Ex;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;

import java.util.List;
import java.util.Objects;

final class RdpActiveXMonitors {

    // The primary screen if there is no window
    static WinDef.RECT getScreenBounds(WinDef.HWND window) {
        return getInfo(window).rcMonitor;
    }

    static WinDef.RECT getWorkArea(WinDef.HWND window) {
        return getInfo(window).rcWork;
    }

    // Null if the bounds are not on any screen
    static WinDef.RECT getScreenBounds(WinDef.RECT bounds) {
        var info = getInfo(bounds);
        return info != null ? info.rcMonitor : null;
    }

    // Null if the bounds are not on any screen
    static WinDef.RECT getWorkArea(WinDef.RECT bounds) {
        var info = getInfo(bounds);
        return info != null ? info.rcWork : null;
    }

    private static WinUser.MONITORINFO getInfo(WinDef.RECT bounds) {
        var monitor = User32.INSTANCE.MonitorFromRect(bounds, WinUser.MONITOR_DEFAULTTONULL);
        if (monitor == null) {
            return null;
        }

        var info = new WinUser.MONITORINFO();
        User32.INSTANCE.GetMonitorInfo(monitor, info);
        return info;
    }

    private static WinUser.MONITORINFO getInfo(WinDef.HWND window) {
        var info = new WinUser.MONITORINFO();
        User32.INSTANCE.GetMonitorInfo(
                User32.INSTANCE.MonitorFromWindow(window, WinUser.MONITOR_DEFAULTTOPRIMARY), info);
        return info;
    }

    // The ids are the ones that mstsc /l lists, which are the indices of the display devices. Not every display
    // device is an active screen
    static boolean isActive(int id) {
        return getBounds(id) != null;
    }

    // Covers all screens if none of the ids is an active screen
    static WinDef.RECT getBounds(List<Integer> ids) {
        var monitors = ids.stream()
                .map(RdpActiveXMonitors::getBounds)
                .filter(Objects::nonNull)
                .toList();
        var bounds = new WinDef.RECT();
        if (monitors.isEmpty()) {
            bounds.left = User32.INSTANCE.GetSystemMetrics(WinUser.SM_XVIRTUALSCREEN);
            bounds.top = User32.INSTANCE.GetSystemMetrics(WinUser.SM_YVIRTUALSCREEN);
            bounds.right = bounds.left + User32.INSTANCE.GetSystemMetrics(WinUser.SM_CXVIRTUALSCREEN);
            bounds.bottom = bounds.top + User32.INSTANCE.GetSystemMetrics(WinUser.SM_CYVIRTUALSCREEN);
            return bounds;
        }

        bounds.left = monitors.stream().mapToInt(m -> m.left).min().orElseThrow();
        bounds.top = monitors.stream().mapToInt(m -> m.top).min().orElseThrow();
        bounds.right = monitors.stream().mapToInt(m -> m.right).max().orElseThrow();
        bounds.bottom = monitors.stream().mapToInt(m -> m.bottom).max().orElseThrow();
        return bounds;
    }

    private static WinDef.RECT getBounds(int id) {
        // DISPLAY_DEVICE, which starts with its size followed by the device name
        var device = new Memory(840);
        device.clear();
        device.setInt(0, 840);
        if (!User32Ex.INSTANCE.EnumDisplayDevices(null, id, device, 0)) {
            return null;
        }

        var name = device.getWideString(4);
        var bounds = new WinDef.RECT[1];
        User32.INSTANCE.EnumDisplayMonitors(
                null,
                null,
                (monitor, hdc, rect, data) -> {
                    var info = new WinUser.MONITORINFOEX();
                    if (User32.INSTANCE.GetMonitorInfo(monitor, info).booleanValue()
                            && Native.toString(info.szDevice).equals(name)) {
                        bounds[0] = info.rcMonitor;
                        return 0;
                    }
                    return 1;
                },
                new WinDef.LPARAM(0));
        return bounds[0];
    }
}
