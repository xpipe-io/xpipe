package io.xpipe.app.util;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;

import javafx.scene.paint.Color;

import lombok.Value;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;

@Value
public class KdeWindowColors {

    Color activeTitleBar;
    Color inactiveTitleBar;

    private static FileTime cachedTime;
    private static KdeWindowColors cached;

    // Our frame content is styled for the theme, so it would not be readable on other colors.
    // Both colors have to fit, the frame mode should not change with the focus
    public Optional<Color> getTitleBar(boolean dark, boolean focused) {
        if (isDarkColor(activeTitleBar) != dark || isDarkColor(inactiveTitleBar) != dark) {
            return Optional.empty();
        }

        return Optional.of(focused ? activeTitleBar : inactiveTitleBar);
    }

    // The HSB brightness would treat saturated colors like a dark blue as light
    private static boolean isDarkColor(Color color) {
        return color.grayscale().getRed() < 0.5;
    }

    // This is called frequently from the platform thread, so only read the file again if the system colors changed
    public static synchronized Optional<KdeWindowColors> read() {
        try {
            var globals = AppSystemInfo.ofLinux().getConfigDir().resolve("kdeglobals");
            var time = Files.isRegularFile(globals) ? Files.getLastModifiedTime(globals) : null;
            if (!Objects.equals(time, cachedTime)) {
                // Set the time first, so that a file that can't be read is not tried again until it changes
                cachedTime = time;
                cached = null;
                cached = time != null ? parse(IniFile.load(globals)).orElse(null) : null;
            }
            return Optional.ofNullable(cached);
        } catch (Throwable t) {
            ErrorEventFactory.fromThrowable(t).omit().handle();
            return Optional.empty();
        }
    }

    private static Optional<KdeWindowColors> parse(IniFile ini) {
        // KWin only uses the WM colors if the scheme has no header colors
        var header = parseColor(ini.get("Colors:Header", "BackgroundNormal"));
        if (header.isPresent()) {
            var inactiveHeader = parseColor(ini.get("Colors:Header][Inactive", "BackgroundNormal"));
            return Optional.of(new KdeWindowColors(header.get(), inactiveHeader.orElse(header.get())));
        }

        var active = parseColor(ini.get("WM", "activeBackground"));
        var inactive = parseColor(ini.get("WM", "inactiveBackground"));
        if (active.isEmpty() || inactive.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(new KdeWindowColors(active.get(), inactive.get()));
    }

    private static Optional<Color> parseColor(String value) {
        if (value == null) {
            return Optional.empty();
        }

        try {
            var split = value.split(",");
            if (split.length < 3) {
                return Optional.empty();
            }

            return Optional.of(Color.rgb(
                    Integer.parseInt(split[0].strip()),
                    Integer.parseInt(split[1].strip()),
                    Integer.parseInt(split[2].strip())));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
