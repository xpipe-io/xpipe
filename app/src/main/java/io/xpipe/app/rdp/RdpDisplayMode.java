package io.xpipe.app.rdp;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.Translatable;

import javafx.beans.value.ObservableValue;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Arrays;
import java.util.List;

public enum RdpDisplayMode implements Translatable {
    // The mode of the RDP client. Only a choice for a connection, which has no display mode in that case. Otherwise
    // the existing ones without one would count as changed
    @JsonProperty("default")
    DEFAULT {
        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("rdpDisplayModeDefault");
        }
    },
    @JsonProperty("tab")
    TAB {
        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("rdpDisplayModeTab");
        }
    },
    // Opens in the state that the last window was left in, which can be full screen
    @JsonProperty("window")
    WINDOW {
        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("rdpDisplayModeWindow");
        }
    },
    @JsonProperty("fullScreen")
    FULL_SCREEN {
        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("rdpDisplayModeFullScreen");
        }
    },
    @JsonProperty("multiMonitor")
    MULTI_MONITOR {
        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("rdpDisplayModeMultiMonitor");
        }
    };

    public static List<RdpDisplayMode> getClientModes() {
        return Arrays.stream(values()).filter(m -> m != DEFAULT).toList();
    }

    public static ObservableValue<Boolean> unsupported() {
        return BindingsHelper.map(AppPrefs.get().rdpClientType(), c -> c == null || !c.supportsDisplayModes());
    }
}
