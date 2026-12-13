package io.xpipe.app.util;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.NativeBridge;

import javafx.stage.Window;

import com.sun.jna.NativeLong;
import lombok.Getter;
import lombok.SneakyThrows;

import java.lang.reflect.Method;
import java.util.OptionalDouble;

@Getter
public class NativeMacOsWindowControl {

    private final long nsWindow;

    @SneakyThrows
    public NativeMacOsWindowControl(Window stage) {
        Method tkStageGetter = Window.class.getDeclaredMethod("getPeer");
        tkStageGetter.setAccessible(true);
        Object tkStage = tkStageGetter.invoke(stage);
        Method getPlatformWindow = tkStage.getClass().getDeclaredMethod("getPlatformWindow");
        getPlatformWindow.setAccessible(true);
        Object platformWindow = getPlatformWindow.invoke(tkStage);
        Method getNativeHandle = platformWindow.getClass().getMethod("getNativeHandle");
        getNativeHandle.setAccessible(true);
        Object nativeHandle = getNativeHandle.invoke(platformWindow);
        this.nsWindow = (long) nativeHandle;
    }

    public boolean setAppearance(boolean seamlessFrame, boolean darkMode) {
        if (!AppProperties.get().isFullVersion()) {
            return false;
        }

        var lib = NativeBridge.getMacOsLibrary();
        if (lib.isEmpty()) {
            return false;
        }

        try {
            lib.get().setAppearance(new NativeLong(nsWindow), seamlessFrame, darkMode);
        } catch (Throwable e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
        return true;
    }

    public OptionalDouble getCornerRadius() {
        if (!AppProperties.get().isFullVersion()) {
            return OptionalDouble.empty();
        }

        var lib = NativeBridge.getMacOsLibrary();
        if (lib.isEmpty()) {
            return OptionalDouble.empty();
        }

        try {
            var radius = lib.get().getCornerRadius(new NativeLong(nsWindow));
            return radius > 0 ? OptionalDouble.of(radius) : OptionalDouble.empty();
        } catch (Throwable e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return OptionalDouble.empty();
        }
    }
}
