package io.xpipe.app.util;

import io.xpipe.app.core.AppWindowsLock;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.win32.W32APIOptions;

public interface User32Ex extends W32APIOptions {

    User32Ex INSTANCE = Native.load("user32", User32Ex.class, DEFAULT_OPTIONS);

    int SetWindowLongPtr(WinDef.HWND hWnd, int nIndex, AppWindowsLock.WinMsgProc callback);

    int SetWindowLongPtr(WinDef.HWND hWnd, int nIndex, Pointer p);

    int SetWindowLongPtr(WinDef.HWND hWnd, int nIndex, WinDef.HWND w);

    Pointer SetClassLongPtr(WinDef.HWND hWnd, int nIndex, Pointer value);

    WinDef.HCURSOR LoadCursor(WinDef.HINSTANCE instance, Pointer name);

    boolean EnumDisplayDevices(String device, int index, Pointer displayDevice, int flags);

    long SetTimer(WinDef.HWND hWnd, long id, int elapse, Pointer callback);

    boolean KillTimer(WinDef.HWND hWnd, long id);

    boolean ScreenToClient(WinDef.HWND hWnd, WinDef.POINT point);

    boolean ShowWindowAsync(WinDef.HWND hWnd, int cmd);

    boolean SetWindowText(WinDef.HWND hWnd, String text);

    int GetDpiForWindow(WinDef.HWND hWnd);

    boolean AdjustWindowRectExForDpi(WinDef.RECT rect, int style, boolean menu, int exStyle, int dpi);

    WinDef.HWND GetFocus();

    boolean IsChild(WinDef.HWND parent, WinDef.HWND hWnd);
}
