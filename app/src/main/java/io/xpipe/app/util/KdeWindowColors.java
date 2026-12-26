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
    private static Optional<KdeWindowColors> cached;

    public boolean isDark() {
        return activeTitleBar.getBrightness() < 0.5 && inactiveTitleBar.getBrightness() < 0.5;
    }

    public boolean isLight() {
        return activeTitleBar.getBrightness() >= 0.5 && inactiveTitleBar.getBrightness() >= 0.5;
    }

    // This is called frequently from the platform thread, so only read the files again if the system colors changed
    public static synchronized Optional<KdeWindowColors> read() {
        try {
            var globals = AppSystemInfo.ofLinux().getConfigDir().resolve("kdeglobals");
            var time = Files.isRegularFile(globals) ? Files.getLastModifiedTime(globals) : null;
            if (cached == null || !Objects.equals(time, cachedTime)) {
                cached = readFiles(globals);
                cachedTime = time;
            }
            return cached;
        } catch (Throwable t) {
            ErrorEventFactory.fromThrowable(t).omit().handle();
            return Optional.empty();
        }
    }

    private static Optional<KdeWindowColors> readFiles(Path globalsFile) throws IOException {
        var info = AppSystemInfo.ofLinux();
        var globals = load(globalsFile);
        var colors = globals.flatMap(KdeWindowColors::parse);
        if (colors.isPresent()) {
            return colors;
        }

        var scheme = globals.map(ini -> ini.get("General", "ColorScheme"));
        if (scheme.isEmpty()) {
            return Optional.empty();
        }

        var dataDirs = new ArrayList<Path>();
        dataDirs.add(info.getDataDir());
        dataDirs.addAll(info.getSystemDataDirs());

        for (var dir : dataDirs) {
            var schemeColors = load(dir.resolve("color-schemes", scheme.get() + ".colors"))
                    .flatMap(KdeWindowColors::parse);
            if (schemeColors.isPresent()) {
                return schemeColors;
            }
        }
        return Optional.empty();
    }

    private static Optional<IniFile> load(Path file) throws IOException {
        return Files.isRegularFile(file) ? Optional.of(IniFile.load(file)) : Optional.empty();
    }

    private static Optional<KdeWindowColors> parse(IniFile ini) {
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
