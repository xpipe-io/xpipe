package io.xpipe.app.identity;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.prefs.AppPrefs;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.value.ObservableValue;

import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Value
@Builder(toBuilder = true)
@Jacksonized
public class IdentityMode {

    public static final IdentityMode DEFAULT =
            IdentityMode.builder().id("default").build();

    public static final IdentityMode AGENT =
            IdentityMode.builder().id("agent").build();

    public static IdentityMode createCustom(String name) {
        return IdentityMode.builder().id(UUID.randomUUID().toString()).name(name).build();
    }

    public static List<IdentityMode> getAll() {
        var all = new ArrayList<IdentityMode>();
        all.add(DEFAULT);
        // The agent mode is only relevant if there is an agent that can use it
        if (AppPrefs.get() != null && AppPrefs.get().agent().getValue() != null) {
            all.add(AGENT);
        }
        var custom = AppPrefs.get() != null ? AppPrefs.get().identityModes().getValue() : null;
        if (custom != null) {
            all.addAll(custom);
        }
        return all;
    }

    public static Optional<IdentityMode> getById(String id) {
        return getAll().stream().filter(mode -> mode.getId().equals(id)).findFirst();
    }

    @NonNull
    String id;

    // Built-in modes don't have a name and use a translated one instead
    String name;

    public boolean isBuiltIn() {
        return name == null;
    }

    public ObservableValue<String> getDisplayName() {
        return isBuiltIn() ? AppI18n.observable(getBuiltInKey()) : new ReadOnlyStringWrapper(name);
    }

    public ObservableValue<String> getDescription() {
        return AppI18n.observable(isBuiltIn() ? getBuiltInKey() + "Description" : "identityModeCustomDescription");
    }

    public String getIcon() {
        if (equals(AGENT)) {
            return "mdi2r-robot-outline";
        }

        return isBuiltIn() ? "mdi2a-account-outline" : "mdi2a-account-cog-outline";
    }

    private String getBuiltInKey() {
        return "identityMode" + Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }
}
