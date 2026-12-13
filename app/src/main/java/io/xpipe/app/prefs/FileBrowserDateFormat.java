package io.xpipe.app.prefs;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.util.HumanReadableFormat;

import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableValue;

import lombok.Getter;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

@Getter
public enum FileBrowserDateFormat implements PrefsChoiceValue {
    FULL("full", 155) {
        @Override
        public String format(LocalDateTime dateTime, Locale locale) {
            return DateTimeFormatter.ofPattern("dd LLL yyyy HH:mm", locale).format(dateTime);
        }
    },
    ISO("iso", 150) {
        @Override
        public String format(LocalDateTime dateTime, Locale locale) {
            return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", locale).format(dateTime);
        }
    },
    SYSTEM("system", 155) {
        @Override
        public String format(LocalDateTime dateTime, Locale locale) {
            return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                    .withLocale(Locale.getDefault(Locale.Category.FORMAT))
                    .format(dateTime);
        }
    },
    COMPACT("compact", 130) {
        @Override
        public String format(LocalDateTime dateTime, Locale locale) {
            return HumanReadableFormat.date(dateTime);
        }

        @Override
        protected String example(Locale locale) {
            return format(EXAMPLE_TIME, locale) + " / " + format(EXAMPLE_TIME.minusYears(1), locale);
        }
    };

    private static final LocalDateTime EXAMPLE_TIME = LocalDateTime.now();

    private final String id;
    private final int columnWidth;

    FileBrowserDateFormat(String id, int columnWidth) {
        this.id = id;
        this.columnWidth = columnWidth;
    }

    public abstract String format(LocalDateTime dateTime, Locale locale);

    public String format(LocalDateTime dateTime) {
        return format(dateTime, AppI18n.activeLanguage().getValue().getLocale());
    }

    protected String example(Locale locale) {
        return format(EXAMPLE_TIME, locale);
    }

    @Override
    public ObservableValue<String> toTranslatedString() {
        return Bindings.createStringBinding(
                () -> example(AppI18n.activeLanguage().getValue().getLocale()), AppI18n.activeLanguage());
    }
}
