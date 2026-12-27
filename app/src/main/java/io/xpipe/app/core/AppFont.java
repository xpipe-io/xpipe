package io.xpipe.app.core;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;

import javafx.scene.text.Font;

import org.kordamp.ikonli.IkonResolverProvider;
import org.kordamp.ikonli.javafx.FontIcon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;

public class AppFont {

    public static void init() {
        var dir = AppInstallation.ofCurrent().getFontsPath();
        var loaded = new HashSet<String>();
        var ikonliFonts = new ConcurrentHashMap<String, Font>();

        TrackEvent.info("Loading ikonli fonts ...");
        // Fonts loaded from jar or jrt URLs are copied to a temp file first, so load them from the installation instead.
        // This must happen before the first FontIcon is created as the resolver keeps the first font loader
        IkonResolverProvider.getInstance(handler -> {
            // Many handlers share the same font file, so only load each file once
            var font = ikonliFonts.computeIfAbsent(handler.getFontResource().toExternalForm(), url -> {
                var name = url.substring(url.lastIndexOf('/') + 1);
                var file = loadFile(dir.resolve(name), 16);
                if (file != null) {
                    loaded.add(name);
                    return file;
                }

                return Font.loadFont(url, 16);
            });
            handler.setFont(font);
        });
        new FontIcon("mdi2s-stop");
        new FontIcon("mdal-360");
        new FontIcon("bi-alarm");

        TrackEvent.info("Loading bundled fonts ...");
        try (var list = Files.list(dir)) {
            list.filter(file -> file.getFileName().toString().endsWith(".ttf"))
                    .filter(file -> !loaded.contains(file.getFileName().toString()))
                    .forEach(file -> {
                        try {
                            loadFile(file, 11);
                        } catch (Throwable t) {
                            // Font loading can fail in rare cases. This is however not important, so we can just ignore
                            // it
                            ErrorEventFactory.fromThrowable(t).expected().omit().handle();
                        }
                    });
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).expected().omit().handle();
        }
    }

    private static Font loadFile(Path file, double size) {
        if (!Files.isRegularFile(file)) {
            return null;
        }

        // JavaFX does not decode file URLs, so the path must not be percent-encoded.
        // Paths containing URL delimiters like # or ? can't be expressed this way and go through a temp file instead
        var path = file.toAbsolutePath().toString().replace('\\', '/');
        if (!path.contains("#") && !path.contains("?")) {
            var font = Font.loadFont("file:" + (path.startsWith("/") ? "" : "/") + path, size);
            if (font != null) {
                return font;
            }
        }

        try (var in = Files.newInputStream(file)) {
            return Font.loadFont(in, size);
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).expected().omit().handle();
            return null;
        }
    }
}
