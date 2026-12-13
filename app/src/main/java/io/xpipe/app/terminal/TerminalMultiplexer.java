package io.xpipe.app.terminal;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.PrefsCapabilities;
import io.xpipe.app.prefs.PrefsCapability;
import io.xpipe.app.prefs.PrefsCapabilityProvider;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialect;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface TerminalMultiplexer extends PrefsCapabilityProvider {

    @Override
    default PrefsCapabilities getCapabilities() {
        var windows = OsType.ofLocal() == OsType.WINDOWS
                ? PrefsCapability.of(
                        "terminalMultiplexerCapabilityNativeWindows",
                        requiresUnixEnvironment() ? PrefsCapability.Type.UNSUPPORTED : PrefsCapability.Type.SUPPORTED)
                : null;
        return PrefsCapabilities.of(
                windows, PrefsCapability.of("terminalCapabilitySplitView", PrefsCapability.Type.of(supportsSplitView())));
    }

    static List<Class<?>> getClasses() {
        var l = new ArrayList<Class<?>>();
        l.add(TmuxTerminalMultiplexer.class);
        l.add(ZellijTerminalMultiplexer.class);
        l.add(HerdrTerminalMultiplexer.class);
        l.add(ScreenTerminalMultiplexer.class);
        return l;
    }

    static TerminalMultiplexer determineDefault(TerminalMultiplexer existing) {
        if (!AppProperties.get().isInitialLaunch()
                || OsType.ofLocal() == OsType.WINDOWS
                || AppDistributionType.get() == AppDistributionType.WEBTOP) {
            return existing;
        }

        try {
            if (existing != null && existing.shouldSelect()) {
                return existing;
            }

            var all = List.of(new TmuxTerminalMultiplexer(), new ZellijTerminalMultiplexer());
            for (TerminalMultiplexer m : all) {
                if (m.shouldSelect()) {
                    return m;
                }
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }

        return null;
    }

    static String literalArgument(ShellDialect dialect, String s) {
        return dialect.literalArgument(s);
    }

    static Optional<String> getPaneDirectory(ShellControl control) {
        // The pane scripts are Windows scripts run through WSL interop
        // cmd.exe can't use the WSL home directory as its working directory, so use the local shell directory instead
        if (control.isLocal() || OsType.ofLocal() != OsType.WINDOWS) {
            return Optional.empty();
        }

        try {
            var dir = FilePath.of(AppProperties.get().getDataDir().resolve("shell"));
            return Optional.of(control.getLocalSystemAccess()
                    .translateFromLocalSystemPath(dir)
                    .toString());
        } catch (Exception ex) {
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
            return Optional.empty();
        }
    }

    boolean requiresUnixEnvironment();

    boolean isSupported() throws Exception;

    List<WebtopApp> getRequiredWebtopApps();

    boolean supportsSplitView();

    String getDocsLink();

    boolean shouldSelect() throws Exception;

    void checkSupported(ShellControl sc) throws Exception;

    ShellScript launchForExistingSession(ShellControl control, TerminalLaunchConfiguration config) throws Exception;

    ShellScript launchNewSession(ShellControl control, TerminalLaunchConfiguration config) throws Exception;
}
