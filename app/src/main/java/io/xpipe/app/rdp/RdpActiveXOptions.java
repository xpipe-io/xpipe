package io.xpipe.app.rdp;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.RdpConfig;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

// Translates the .rdp file options that have an equivalent control property, all others are ignored
final class RdpActiveXOptions {

    private final RdpConfig options;
    private final RdpActiveXDispatch control;
    private final RdpActiveXDispatch advanced;

    private RdpActiveXOptions(RdpConfig options, RdpActiveXDispatch control, RdpActiveXDispatch advanced) {
        this.options = options;
        this.control = control;
        this.advanced = advanced;
    }

    static void apply(RdpConfig options, RdpActiveXDispatch control, RdpActiveXDispatch advanced) {
        if (options != null) {
            new RdpActiveXOptions(options, control, advanced).apply();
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
        string("loadbalanceinfo", v -> advanced.put("LoadBalanceInfo", v));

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

        if (has("keyboardhook") || has("alternate shell") || has("shell working directory")) {
            try (var secured = control.newestChild("SecuredSettings", 3, 2)) {
                integer("keyboardhook", v -> secured.put("KeyboardHookMode", v));
                string("alternate shell", v -> secured.put("StartProgram", v));
                string("shell working directory", v -> secured.put("WorkDir", v));
            }
        }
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
