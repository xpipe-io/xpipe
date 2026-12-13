package io.xpipe.app.prefs;

import io.xpipe.app.core.AppI18n;

import javafx.beans.value.ObservableValue;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum SyncMode implements PrefsChoiceValue {
    INSTANT {
        @Override
        public String getId() {
            return "instant";
        }

        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("syncModeInstant");
        }
    },
    INSTANT_SQUASHED {
        @Override
        public String getId() {
            return "instantSquashed";
        }

        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("syncModeInstantSquashed");
        }
    },
    SESSION {
        @Override
        public String getId() {
            return "session";
        }

        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("syncModeSession");
        }
    },
    MANUAL {
        @Override
        public String getId() {
            return "manual";
        }

        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable("syncModeManual");
        }
    };

    public boolean isInstant() {
        return this == INSTANT || this == INSTANT_SQUASHED;
    }
}
