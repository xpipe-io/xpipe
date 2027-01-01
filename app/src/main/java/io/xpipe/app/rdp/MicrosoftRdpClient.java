package io.xpipe.app.rdp;

import io.xpipe.app.comp.base.ChoiceComp;
import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.util.*;

import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinUser;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;

import lombok.Builder;
import lombok.Getter;
import lombok.experimental.SuperBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

@SuperBuilder(toBuilder = true)
@Getter
public abstract class MicrosoftRdpClient implements ExternalRdpClient {

    @SuppressWarnings("unused")
    static <T extends MicrosoftRdpClient> OptionsBuilder createSharedOptions(Property<T> property) {
        var displayMode = new SimpleObjectProperty<>(property.getValue().getDisplayMode());
        var useSystemDisplayScale =
                new SimpleBooleanProperty(property.getValue().isUseSystemDisplayScale());

        return new OptionsBuilder()
                .nameAndDescription("rdpDisplayMode")
                .addComp(
                        ChoiceComp.ofTranslatable(displayMode, RdpDisplayMode.getClientModes(), false)
                                .maxWidth(600),
                        displayMode)
                .nameAndDescription("rdpUseSystemDisplayScale")
                .addToggle(useSystemDisplayScale)
                .bind(
                        () -> {
                            MicrosoftRdpClientBuilder<T, ?> b = LombokHelper.toBuilder(property.getValue());
                            return b.displayMode(displayMode.get())
                                    .useSystemDisplayScale(useSystemDisplayScale.get())
                                    .build();
                        },
                        property);
    }

    // A second connection to the same session would take it over, so further RemoteApps are started in the existing one
    private static final Map<String, CompletableFuture<RdpActiveXHost>> REMOTE_APP_HOSTS = new HashMap<>();

    private final RdpDisplayMode displayMode;

    private final boolean useSystemDisplayScale;

    public RdpDisplayMode getDisplayMode() {
        return displayMode != null ? displayMode : RdpDisplayMode.TAB;
    }

    protected abstract Path getActiveXLibrary();

    protected List<Path> getActiveXLibrarySearchPaths() {
        return List.of(getActiveXLibrary());
    }

    protected boolean requestsNewOutputPresenter() {
        return false;
    }

    @Override
    public boolean isAvailable() {
        return Files.isRegularFile(getActiveXLibrary());
    }

    @Override
    public void launch(RdpLaunchConfig configuration) throws Exception {
        // An explicitly selected client is launched even if it is not available anymore
        var library = getActiveXLibrary();
        if (!Files.isRegularFile(library)) {
            var name = AppI18n.get(LombokHelper.getJsonTypeId(getClass()));
            var searched = getActiveXLibrarySearchPaths().stream()
                    .map(Path::toString)
                    .collect(Collectors.joining("\n"));
            throw ErrorEventFactory.expected(new UnsupportedOperationException(
                    name + " is not installed. Searched locations:\n" + searched));
        }

        if (configuration.isRemoteApp()) {
            launchRemoteApp(configuration);
        } else {
            launchDesktop(configuration);
        }
    }

    private void launchDesktop(RdpLaunchConfig configuration) throws Exception {
        var mode = configuration.getDisplayMode() != null && configuration.getDisplayMode() != RdpDisplayMode.DEFAULT
                ? configuration.getDisplayMode()
                : getDisplayMode();
        // A docked window can't be full screen
        if (mode != RdpDisplayMode.TAB || hasConfigValue(configuration, "screen mode id", "2")) {
            launchStandalone(configuration, mode);
            return;
        }

        // Only reset during shutdown
        var window = RemoteDesktopWindow.get();
        if (window == null) {
            throw ErrorEventFactory.expected(new IllegalStateException("The remote desktop window is not available"));
        }

        window.show();
        var bounds = window.getDockBounds();
        RdpActiveXHost host;
        try {
            host = connect(configuration, bounds.getW(), bounds.getH(), window.getScreenScale(), false);
        } catch (Throwable t) {
            // Otherwise the window would stay open without any session
            window.closeIfEmpty();
            throw t;
        }
        var entry = configuration.getEntry();
        window.trackNative(
                configuration.getTitle(),
                entry.getEffectiveIconFile(),
                DataStorage.get().getEffectiveColor(entry),
                entry,
                new RdpActiveXWindowProcess(host, configuration.getTitle(), useSystemDisplayScale));
    }

    private void launchStandalone(RdpLaunchConfig configuration, RdpDisplayMode mode) throws Exception {
        var mainWindow = NativeWinWindowControl.MAIN_WINDOW;
        // The RDP options take precedence over the display mode
        var screenMode = getConfigValue(configuration, "screen mode id");
        if (screenMode == null && (mode == RdpDisplayMode.FULL_SCREEN || mode == RdpDisplayMode.MULTI_MONITOR)) {
            screenMode = "2";
        }
        var state = RdpActiveXWindowState.load();
        var fullScreen = screenMode != null ? screenMode.strip().equals("2") : state != null && state.isFullScreen();
        // Like with mstsc, multiple monitors are only used in full screen
        var multimon = fullScreen
                && (getConfigValue(configuration, "use multimon") != null
                        ? hasConfigValue(configuration, "use multimon", "1")
                        : mode == RdpDisplayMode.MULTI_MONITOR);
        var window = RdpActiveXWindowSettings.builder()
                .title(configuration.getTitle())
                .placementWindow(mainWindow != null ? mainWindow.getWindowHandle() : null)
                .followDpi(useSystemDisplayScale)
                .fullScreen(fullScreen)
                .storeFullScreen(screenMode == null)
                .multimon(multimon)
                .selectedMonitors(multimon ? getSelectedMonitors(configuration) : List.of())
                .build();
        RdpActiveXHost.createStandalone(getActiveXLibrary(), window).connect(createSettings(configuration, false));
    }

    private void launchRemoteApp(RdpLaunchConfig configuration) throws Exception {
        var program = getConfigValue(configuration, "remoteapplicationprogram");
        if (program == null) {
            throw ErrorEventFactory.expected(new IllegalArgumentException("No RemoteApp program is specified"));
        }
        var arguments = getConfigValue(configuration, "remoteapplicationcmdline");

        var key = getRemoteAppKey(configuration);
        // The reused session can close before the program is started in it
        if (!getRemoteAppHost(configuration, key).startRemoteProgram(program, arguments)
                && !getRemoteAppHost(configuration, key).startRemoteProgram(program, arguments)) {
            throw ErrorEventFactory.expected(new IllegalStateException("The RemoteApp session was closed"));
        }
    }

    private String getRemoteAppKey(RdpLaunchConfig configuration) {
        var gateway = configuration.getGateway();
        return String.join(
                ":",
                getClass().getSimpleName(),
                configuration.getHost(),
                String.valueOf(configuration.getPort()),
                String.valueOf(configuration.getBaseUsername()),
                gateway != null ? gateway.getHost() : "");
    }

    @Override
    public boolean reusesExistingSession(RdpLaunchConfig configuration) {
        if (!configuration.isRemoteApp()) {
            return false;
        }

        synchronized (REMOTE_APP_HOSTS) {
            var future = REMOTE_APP_HOSTS.get(getRemoteAppKey(configuration));
            return future != null && !(future.isDone() && future.getNow(null).isClosed());
        }
    }

    private RdpActiveXHost getRemoteAppHost(RdpLaunchConfig configuration, String key) throws Exception {
        CompletableFuture<RdpActiveXHost> future;
        var owner = false;
        // Otherwise two quick launches could both connect, while launches for other sessions don't have to wait
        synchronized (REMOTE_APP_HOSTS) {
            REMOTE_APP_HOSTS.values().removeIf(f -> f.isDone() && f.getNow(null).isClosed());
            future = REMOTE_APP_HOSTS.get(key);
            if (future == null) {
                future = new CompletableFuture<>();
                REMOTE_APP_HOSTS.put(key, future);
                owner = true;
            }
        }

        RdpActiveXHost host;
        if (owner) {
            try {
                // The windows of RemoteApp programs can be placed anywhere on the local screens
                host = connect(
                        configuration,
                        User32.INSTANCE.GetSystemMetrics(WinUser.SM_CXVIRTUALSCREEN),
                        User32.INSTANCE.GetSystemMetrics(WinUser.SM_CYVIRTUALSCREEN),
                        AppDisplayScale.getScreenScale(),
                        true);
                future.complete(host);
            } catch (Throwable e) {
                synchronized (REMOTE_APP_HOSTS) {
                    REMOTE_APP_HOSTS.remove(key, future);
                }
                future.completeExceptionally(e);
                throw e;
            }
        } else {
            try {
                host = future.get();
            } catch (ExecutionException e) {
                throw ErrorEventFactory.expected(new IllegalStateException(
                        "Unable to connect to RemoteApp session", e.getCause()));
            }
        }
        return host;
    }

    private RdpActiveXHost connect(
            RdpLaunchConfig configuration, int width, int height, double screenScale, boolean remoteApp)
            throws Exception {
        var scale = useSystemDisplayScale ? AppDisplayScale.roundToRdpScalePercent(screenScale) : 100;
        var host = RdpActiveXHost.create(getActiveXLibrary(), width, height, scale);
        host.connect(createSettings(configuration, remoteApp));
        return host;
    }

    private RdpActiveXConnectionSettings createSettings(RdpLaunchConfig configuration, boolean remoteApp) {
        var hasUser = configuration.getUsername() != null;
        var password = configuration.getPassword();
        var settings = RdpActiveXConnectionSettings.builder()
                .title(configuration.getTitle())
                .host(configuration.getHost())
                .port(configuration.getPort())
                .username(hasUser ? configuration.getUsernameWithoutDomain() : null)
                .domain(hasUser ? configuration.getDomain().orElse(null) : null)
                .password(password != null ? password.getSecretValue() : null)
                .remoteApp(remoteApp)
                .preconnectionBlob(getConfigValue(configuration, "pcb"))
                .options(configuration.getConfig())
                .newOutputPresenter(requestsNewOutputPresenter());
        var gateway = configuration.getGateway();
        if (gateway != null) {
            settings.gatewayHost(gateway.getHost());
            if (gateway.getUsername() != null && gateway.getPassword() != null) {
                settings.gatewayUsername(gateway.getUsernameWithoutDomain())
                        .gatewayDomain(gateway.getDomain().orElse(null))
                        .gatewayPassword(gateway.getPassword().getSecretValue());
            }
        }
        return settings.build();
    }

    private static String getConfigValue(RdpLaunchConfig configuration, String key) {
        return configuration.getConfig().get(key).map(RdpConfig.TypedValue::getValue).orElse(null);
    }

    // The ids are specific to a system, so a config from another system can list screens that don't exist here
    private static List<Integer> getSelectedMonitors(RdpLaunchConfig configuration) {
        var value = getConfigValue(configuration, "selectedmonitors");
        if (value == null) {
            return List.of();
        }

        var ids = new ArrayList<Integer>();
        for (var part : value.split("[,;]")) {
            try {
                var id = Integer.parseInt(part.strip());
                if (!ids.contains(id) && RdpActiveXMonitors.isActive(id)) {
                    ids.add(id);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return ids;
    }

    private static boolean hasConfigValue(RdpLaunchConfig configuration, String key, String value) {
        var found = getConfigValue(configuration, key);
        return found != null && found.strip().equals(value);
    }

    @Override
    public boolean supportsPasswordPassing() {
        return true;
    }

    // The ActiveX control can only use a password that is passed to it
    @Override
    public boolean supportsPasswordPrompt() {
        return false;
    }

    @Override
    public boolean supportsAdditionalRdpOptions() {
        return true;
    }

    @Override
    public boolean supportsRemoteApps() {
        return true;
    }

    @Override
    public boolean supportsDisplayModes() {
        return true;
    }

    @Override
    public boolean supportsHypervConnections() {
        return true;
    }
}
