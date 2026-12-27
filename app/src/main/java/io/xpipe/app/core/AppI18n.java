package io.xpipe.app.core;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.GlobalObjectProperty;
import io.xpipe.app.platform.PlatformState;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.SupportedLocale;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.value.ObservableValue;

import java.lang.ref.WeakReference;
import java.util.*;

public class AppI18n {

    private static AppI18n INSTANCE;
    // Captured before the default locale is overridden, so that formatting can keep following the OS settings
    private static final Locale OS_FORMAT_LOCALE = Locale.getDefault(Locale.Category.FORMAT);
    private final Property<AppI18nData> currentLanguage = new GlobalObjectProperty<>();
    private final Property<SupportedLocale> currentLocale = new GlobalObjectProperty<>();
    private final Map<String, WeakReference<ObservableValue<String>>> observableCache = new HashMap<>();
    private AppI18nData english;

    public AppI18n() {
        currentLocale.bind(BindingsHelper.map(
                currentLanguage,
                appI18nData -> appI18nData != null ? appI18nData.getLocale() : SupportedLocale.getEnglish()));
    }

    public static ObservableValue<SupportedLocale> activeLanguage() {
        if (INSTANCE == null) {
            return new GlobalObjectProperty<>(SupportedLocale.getEnglish());
        }

        return INSTANCE.currentLocale;
    }

    public static void init() throws Exception {
        if (INSTANCE == null) {
            INSTANCE = new AppI18n();
        }
        INSTANCE.load();
    }

    public static AppI18n get() {
        return INSTANCE;
    }

    public static ObservableValue<String> observable(String s, Object... vars) {
        return INSTANCE.observableImpl(s, vars);
    }

    public static ObservableValue<String> observable(ObservableValue<String> s, Object... vars) {
        return BindingsHelper.flatMapNullable(s, v -> v != null ? INSTANCE.observableImpl(v, vars) : null);
    }

    public static String get(String s, Object... vars) {
        return INSTANCE.getLocalised(s, vars);
    }

    private ObservableValue<String> observableImpl(String s, Object... vars) {
        if (s == null) {
            return null;
        }

        var key = getKey(s);

        // Don't cache vars
        if (vars.length > 0) {
            return Bindings.createStringBinding(
                    () -> {
                        return getLocalised(key, vars);
                    },
                    currentLanguage);
        }

        synchronized (this) {
            var ref = observableCache.get(key);
            var found = ref != null ? ref.get() : null;
            if (found != null) {
                return found;
            }
        }

        // Creating the binding locks the language property, which must not happen while holding this lock
        // as the language listeners call back into here
        var binding = Bindings.createStringBinding(
                () -> {
                    return getLocalised(key, vars);
                },
                currentLanguage);
        synchronized (this) {
            var ref = observableCache.get(key);
            var found = ref != null ? ref.get() : null;
            if (found != null) {
                return found;
            }

            observableCache.values().removeIf(r -> r.get() == null);
            observableCache.put(key, new WeakReference<>(binding));
            return binding;
        }
    }

    private void load() throws Exception {
        if (english == null) {
            english = AppI18nData.load(SupportedLocale.getEnglish());
            setDefaultLocale(Locale.ENGLISH);

            // Load bundled JDK locale resources by initializing the classes
            for (var value : SupportedLocale.values()) {
                value.getLocale().getDisplayName();
            }
        }

        if (currentLanguage.getValue() == null && PlatformState.getCurrent() == PlatformState.RUNNING) {
            if (AppPrefs.get() != null) {
                // Perform initial update on platform thread
                PlatformThread.runLaterIfNeededBlocking(() -> {
                    AppPrefs.get().language().subscribe(n -> {
                        try {
                            var newValue = n == SupportedLocale.getEnglish()
                                    ? english
                                    : n != null ? AppI18nData.load(n) : null;
                            PlatformThread.runLaterIfNeeded(() -> {
                                currentLanguage.setValue(newValue);
                                setDefaultLocale(n != null ? n.getLocale() : Locale.ENGLISH);
                            });
                        } catch (Exception e) {
                            ErrorEventFactory.fromThrowable(e).handle();
                        }
                    });
                });
            }
        }
    }

    private static void setDefaultLocale(Locale locale) {
        Locale.setDefault(locale);
        Locale.setDefault(Locale.Category.FORMAT, OS_FORMAT_LOCALE);
    }

    private String getKey(String s) {
        var key = s;
        if (s.startsWith("app.")) {
            key = key.substring(key.indexOf(".") + 1);
        }
        return key;
    }

    private String getLocalised(String s, Object... vars) {
        var key = getKey(s);
        if (english == null) {
            return key;
        }

        if (currentLanguage.getValue() != null) {
            var localisedString = currentLanguage.getValue().getLocalised(key, vars);
            if (localisedString.isPresent()) {
                return localisedString.get();
            }
        }

        if (english != null) {
            var localisedString = english.getLocalised(key, vars);
            if (localisedString.isPresent()) {
                return localisedString.get();
            }
        }

        TrackEvent.warn("Translation key not found for " + key);
        return key;
    }

    public String getMarkdownTranslation(String name) {
        if (name.contains(":")) {
            name = name.substring(name.indexOf(":") + 1);
        }

        if (currentLanguage.getValue() != null
                && currentLanguage.getValue().getMarkdownTranslations().containsKey(name)) {
            var localisedString =
                    currentLanguage.getValue().getMarkdownTranslations().get(name);
            return localisedString;
        }

        if (english.getMarkdownTranslations().containsKey(name)) {
            var localisedString = english.getMarkdownTranslations().get(name);
            return localisedString;
        }

        TrackEvent.withWarn("Markdown translation for key " + name + " not found")
                .handle();
        return "";
    }
}
