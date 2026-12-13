package io.xpipe.app.core;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.prefs.AppPrefs;

import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.scene.Scene;
import javafx.scene.layout.Region;

import atlantafx.base.theme.Styles;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

public class AppStyle {

    private static final Map<Path, String> STYLESHEET_CONTENTS = new LinkedHashMap<>();
    private static final Map<AppTheme, String> THEME_SPECIFIC_STYLESHEET_CONTENTS = new LinkedHashMap<>();
    private static final Map<AppTheme, String> THEME_PREFERENCES_STYLESHEET_CONTENTS = new LinkedHashMap<>();
    private static final WeakHashMap<Scene, Object> scenes = new WeakHashMap<>();
    private static String FONT_CONTENTS = null;
    private static String FONT_SIZES_CONTENTS = null;
    private static boolean LISTENERS_ADDED = false;

    public static void init() {
        if (STYLESHEET_CONTENTS.size() > 0) {
            return;
        }

        TrackEvent.info("Loading stylesheets ...");
        loadStylesheets();

        // This is called again when reloading stylesheets, so don't add the listeners multiple times
        if (LISTENERS_ADDED) {
            return;
        }
        LISTENERS_ADDED = true;

        if (AppPrefs.get() != null) {
            AppPrefs.get().useSystemFont().addListener((c, o, n) -> {
                changeFontUsage(n);
            });
            AppPrefs.get().theme().addListener((c, o, n) -> {
                changeTheme(n);
            });
        }

        var fxPrefs = Platform.getPreferences();
        fxPrefs.accentColorProperty().addListener((c, o, n) -> {
            changePlatformPreferences();
        });
    }

    private static void add(Scene scene, String stylesheet) {
        if (stylesheet != null && !stylesheet.isBlank()) {
            scene.getStylesheets().add(stylesheet);
        }
    }

    private static void loadStylesheets() {
        AppResources.with(AppResources.MAIN_MODULE, "font-config/inter-font.css", path -> {
            var bytes = Files.readAllBytes(path);
            FONT_CONTENTS = "data:text/css;base64," + Base64.getEncoder().encodeToString(bytes);
        });

        for (var module : AppExtensionManager.getInstance().getContentModules()) {
            // Use data URLs because module path URLs are not accepted
            // by JavaFX as it does not use Path objects to load stylesheets
            AppResources.with(module.getName(), "style", path -> {
                if (!Files.exists(path)) {
                    return;
                }

                TrackEvent.trace("Loading styles for module " + module.getName());
                Files.walkFileTree(path, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        try {
                            var bytes = Files.readAllBytes(file);
                            if (file.getFileName().toString().endsWith(".bss")) {
                                var s = "data:application/octet-stream;base64,"
                                        + Base64.getEncoder().encodeToString(bytes);
                                STYLESHEET_CONTENTS.put(file, s);
                            } else if (file.getFileName().toString().endsWith(".css")) {
                                var s = "data:text/css;base64,"
                                        + Base64.getEncoder().encodeToString(bytes);
                                STYLESHEET_CONTENTS.put(file, s);
                            }
                        } catch (IOException ex) {
                            ErrorEventFactory.fromThrowable(ex)
                                    .omitted(true)
                                    .build()
                                    .handle();
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
            });
        }

        AppResources.with(AppResources.MAIN_MODULE, "theme", path -> {
            if (!Files.exists(path)) {
                return;
            }

            for (AppTheme theme : AppTheme.ALL) {
                var file = path.resolve(theme.getId() + ".css");
                var bytes = Files.readAllBytes(file);
                var s = "data:text/css;base64," + Base64.getEncoder().encodeToString(bytes);
                THEME_SPECIFIC_STYLESHEET_CONTENTS.put(theme, s);
                THEME_PREFERENCES_STYLESHEET_CONTENTS.put(
                        theme, Styles.toDataURI(theme.getPlatformPreferencesStylesheet()));
            }
        });
    }

    private static void changeFontUsage(boolean use) {
        if (!use) {
            scenes.keySet().forEach(scene -> {
                add(scene, FONT_CONTENTS);
            });
        } else {
            scenes.keySet().forEach(scene -> {
                scene.getStylesheets().remove(FONT_CONTENTS);
            });
        }
        // The font sizes depend on whether the system font is used
        updateFontSizes();
    }

    private static String createFontSizesStylesheet() {
        return Styles.toDataURI(AppFontSizes.getEffective().toStylesheet());
    }

    // The font sizes stylesheet is always added last, so that it wins over other rules with the same specificity
    private static void updateFontSizes() {
        var old = FONT_SIZES_CONTENTS;
        FONT_SIZES_CONTENTS = createFontSizesStylesheet();
        scenes.keySet().forEach(scene -> {
            if (old != null) {
                scene.getStylesheets().remove(old);
            }
            add(scene, FONT_SIZES_CONTENTS);
        });
    }

    private static void changePlatformPreferences() {
        if (AppPrefs.get() == null) {
            return;
        }

        var t = AppPrefs.get().theme().getValue();
        if (t == null) {
            return;
        }

        scenes.keySet().forEach(scene -> {
            scene.getStylesheets().remove(THEME_PREFERENCES_STYLESHEET_CONTENTS.get(t));
        });
        THEME_PREFERENCES_STYLESHEET_CONTENTS.clear();
        for (AppTheme theme : AppTheme.ALL) {
            THEME_PREFERENCES_STYLESHEET_CONTENTS.put(
                    theme, Styles.toDataURI(theme.getPlatformPreferencesStylesheet()));
        }
        scenes.keySet().forEach(scene -> {
            add(scene, THEME_PREFERENCES_STYLESHEET_CONTENTS.get(t));
        });
    }

    private static void changeTheme(AppTheme theme) {
        scenes.keySet().forEach(scene -> {
            scene.getStylesheets().removeAll(THEME_SPECIFIC_STYLESHEET_CONTENTS.values());
            scene.getStylesheets().removeAll(THEME_PREFERENCES_STYLESHEET_CONTENTS.values());
            add(scene, THEME_SPECIFIC_STYLESHEET_CONTENTS.get(theme));
            add(scene, THEME_PREFERENCES_STYLESHEET_CONTENTS.get(theme));
        });
        updateFontSizes();
    }

    public static void reloadStylesheets(Scene scene) {
        STYLESHEET_CONTENTS.clear();
        THEME_SPECIFIC_STYLESHEET_CONTENTS.clear();
        THEME_PREFERENCES_STYLESHEET_CONTENTS.clear();
        FONT_CONTENTS = "";

        init();
        scene.getStylesheets().clear();
        addStylesheets(scene);
    }

    public static void addStylesheets(Scene scene) {
        if (AppPrefs.get() != null && !AppPrefs.get().useSystemFont().getValue()) {
            add(scene, FONT_CONTENTS);
        }

        STYLESHEET_CONTENTS.values().forEach(s -> {
            add(scene, s);
        });
        if (AppPrefs.get() != null) {
            var t = AppPrefs.get().theme().getValue();
            if (t != null) {
                add(scene, THEME_SPECIFIC_STYLESHEET_CONTENTS.get(t));
                add(scene, THEME_PREFERENCES_STYLESHEET_CONTENTS.get(t));
            }
        }

        // The prefs might have been loaded since the last update
        if (!createFontSizesStylesheet().equals(FONT_SIZES_CONTENTS)) {
            updateFontSizes();
        }
        add(scene, FONT_SIZES_CONTENTS);

        scenes.put(scene, null);
    }

    public static void addSizePseudoClasses(Region r) {
        Listeners.subscribeWeak(r, AppSizeBreakpoints.compactMode(), (region, v) -> {
            region.pseudoClassStateChanged(PseudoClass.getPseudoClass("compact"), v);
        });
        Listeners.subscribeWeak(r, AppSizeBreakpoints.portraitMode(), (region, v) -> {
            region.pseudoClassStateChanged(PseudoClass.getPseudoClass("portrait"), v);
        });
    }
}
