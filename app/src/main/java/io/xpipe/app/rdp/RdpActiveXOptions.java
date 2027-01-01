package io.xpipe.app.rdp;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.RdpConfig;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

// Translates the .rdp file options that have an equivalent control property, all others are ignored
final class RdpActiveXOptions {

    private final RdpConfig options;
    private final RdpActiveXDispatch control;
    private final RdpActiveXDispatch advanced;
    private final BiConsumer<String, Boolean> extended;

    private RdpActiveXOptions(
            RdpConfig options,
            RdpActiveXDispatch control,
            RdpActiveXDispatch advanced,
            BiConsumer<String, Boolean> extended) {
        this.options = options;
        this.control = control;
        this.advanced = advanced;
        this.extended = extended;
    }

    static void apply(
            RdpConfig options,
            RdpActiveXDispatch control,
            RdpActiveXDispatch advanced,
            BiConsumer<String, Boolean> extended) {
        if (options != null) {
            new RdpActiveXOptions(options, control, advanced, extended).apply();
        }
    }

    private void apply() {
        bool("redirectclipboard", v -> advanced.put("RedirectClipboard", v));
        bool("redirectprinters", v -> advanced.put("RedirectPrinters", v));
        bool("redirectsmartcards", v -> advanced.put("RedirectSmartCards", v));
        bool("redirectcomports", v -> advanced.put("RedirectPorts", v));
        bool("redirectdrives", v -> advanced.put("RedirectDrives", v));
        // The properties can only redirect everything, so a list of specific drives or devices is not applied
        string("drivestoredirect", v -> {
            if (v.equals("*")) {
                advanced.put("RedirectDrives", true);
            }
        });
        string("devicestoredirect", v -> {
            if (v.equals("*")) {
                advanced.put("RedirectDevices", true);
            }
        });

        integer("audiomode", v -> advanced.put("AudioRedirectionMode", v));
        bool("audiocapturemode", v -> advanced.put("AudioCaptureRedirectionMode", v));
        integer("audioqualitymode", v -> advanced.put("AudioQualityMode", v));
        integer("videoplaybackmode", v -> advanced.put("VideoPlaybackMode", v));

        integer("session bpp", v -> control.put("ColorDepth", v));
        integer("compression", v -> advanced.put("Compress", v));
        integer("bitmapcachepersistenable", v -> advanced.put("BitmapPersistence", v));
        bool("autoreconnection enabled", v -> advanced.put("EnableAutoReconnect", v));
        bool("displayconnectionbar", v -> advanced.put("DisplayConnectionBar", v));
        bool("pinconnectionbar", v -> advanced.put("PinConnectionBar", v));
        integer("autoreconnect max retries", v -> advanced.put("MaxReconnectAttempts", v));
        string("loadbalanceinfo", v -> advanced.put("LoadBalanceInfo", encodeLoadBalanceInfo(v)));

        bool("networkautodetect", v -> advanced.put("BandwidthDetection", v));
        integer("connection type", v -> {
            // 7 is automatic detection, which the control handles separately
            if (v == 7) {
                advanced.put("BandwidthDetection", true);
            } else {
                advanced.put("NetworkConnectionType", v);
            }
        });
        applyPerformanceFlags();

        bool("enablecredsspsupport", v -> advanced.put("EnableCredSspSupport", v));
        bool("administrative session", v -> advanced.put("ConnectToAdministerServer", v));
        bool("enablerdsaadauth", v -> extended.accept("EnableRdsAadAuth", v));
        // Remote Credential Guard and Restricted Admin mode have no official .rdp options, these are the names that
        // MsRdpEx uses. Both exist to not send the credentials to the server, so the delegation is disabled with them
        if (parseInt("redirectedauthentication").orElse(0) == 1
                || parseInt("restrictedlogon").orElse(0) == 1) {
            set("disablecredentialsdelegation", () -> extended.accept("DisableCredentialsDelegation", true));
        }
        bool("disablecredentialsdelegation", v -> extended.accept("DisableCredentialsDelegation", v));
        bool("redirectedauthentication", v -> extended.accept("RedirectedAuthentication", v));
        bool("restrictedlogon", v -> extended.accept("RestrictedLogon", v));

        if (has("keyboardhook") || has("alternate shell") || has("shell working directory")) {
            try (var secured = control.newestChild("SecuredSettings", 3, 2)) {
                integer("keyboardhook", v -> secured.put("KeyboardHookMode", v));
                string("alternate shell", v -> secured.put("StartProgram", v));
                string("shell working directory", v -> secured.put("WorkDir", v));
            }
        }
    }

    // The control sends the bytes of the string as they are, so the UTF-8 bytes of the cookie have to be packed into
    // its characters. The cookie also has to end with a line break and have an even length
    private static String encodeLoadBalanceInfo(String value) {
        var padding = value.getBytes(StandardCharsets.UTF_8).length % 2 == 1 ? " " : "";
        var bytes = (value + padding + "\r\n").getBytes(StandardCharsets.UTF_8);
        var chars = new char[bytes.length / 2];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) ((bytes[2 * i] & 0xFF) | (bytes[2 * i + 1] & 0xFF) << 8);
        }
        return new String(chars);
    }

    private void applyPerformanceFlags() {
        var flags = Map.of(
                "disable wallpaper", 0x1,
                "disable full window drag", 0x2,
                "disable menu anims", 0x4,
                "disable themes", 0x8,
                "disable cursor setting", 0x40,
                "allow font smoothing", 0x80,
                "allow desktop composition", 0x100);
        if (flags.keySet().stream().noneMatch(this::has)) {
            return;
        }

        var value = 0;
        for (var e : flags.entrySet()) {
            if (parseInt(e.getKey()).orElse(0) == 1) {
                value |= e.getValue();
            }
        }
        var finalValue = value;
        set("performance flags", () -> advanced.put("PerformanceFlags", finalValue));
    }

    private boolean has(String key) {
        return options.get(key).isPresent();
    }

    private Optional<Integer> parseInt(String key) {
        return parseInt(options, key);
    }

    static Optional<Integer> parseInt(RdpConfig options, String key) {
        return options.get(key).flatMap(v -> {
            try {
                return Optional.of(Integer.parseInt(v.getValue().strip()));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        });
    }

    private void integer(String key, Consumer<Integer> setter) {
        parseInt(key).ifPresent(v -> set(key, () -> setter.accept(v)));
    }

    private void bool(String key, Consumer<Boolean> setter) {
        parseInt(key).ifPresent(v -> set(key, () -> setter.accept(v != 0)));
    }

    private void string(String key, Consumer<String> setter) {
        options.get(key)
                .map(v -> v.getValue().strip())
                .filter(v -> !v.isEmpty())
                .ifPresent(v -> set(key, () -> setter.accept(v)));
    }

    private void set(String key, Runnable setter) {
        try {
            setter.run();
        } catch (Throwable t) {
            RdpActiveXHost.report(
                    ErrorEventFactory.fromThrowable("Unable to apply RDP option " + key, t).omit());
        }
    }
}
