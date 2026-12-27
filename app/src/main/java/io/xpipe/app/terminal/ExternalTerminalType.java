package io.xpipe.app.terminal;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.prefs.*;
import io.xpipe.app.process.*;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.LombokHelper;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.Translatable;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.value.ObservableValue;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import lombok.Getter;

import java.util.*;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface ExternalTerminalType extends PrefsValue, Translatable, PrefsCapabilityProvider {

    static List<Class<?>> getClasses() {
        var l = new ArrayList<Class<?>>();
        switch (OsType.ofLocal()) {
            case OsType.Windows ignored -> {
                l.add(WindowsTerminalType.class);
                l.add(WezTerminalType.Windows.class);
                l.add(WarpTerminalType.Windows.class);
                l.add(AlacrittyTerminalType.Windows.class);
                l.add(CmdTerminalType.class);
                l.add(PwshTerminalType.class);
                l.add(PowerShellTerminalType.class);
                l.add(TabbyTerminalType.Windows.class);
                l.add(MobaXTermTerminalType.class);
                l.add(SecureCrtTerminalType.class);
                l.add(XShellTerminalType.class);
                l.add(WaveTerminalType.Windows.class);
            }
            case OsType.Linux ignored -> {
                l.add(WezTerminalType.Linux.class);
                l.add(KittyTerminalType.Linux.class);
                l.add(GnomeConsoleType.class);
                l.add(PtyxisTerminalType.class);
                l.add(TerminatorTerminalType.class);
                l.add(TerminologyTerminalType.class);
                l.add(XfceTerminalType.class);
                l.add(ElementaryTerminalType.class);
                l.add(KonsoleTerminalType.class);
                l.add(GuakeTerminalType.class);
                l.add(TildaTerminalType.class);
                l.add(WarpTerminalType.Linux.class);
                l.add(AlacrittyTerminalType.Linux.class);
                l.add(GnomeTerminalType.class);
                l.add(GhosttyTerminalType.Linux.class);
                l.add(YakuakeTerminalType.class);
                l.add(TilixTerminalType.class);
                l.add(CosmicTermTerminalType.class);
                l.add(XTermTerminalType.class);
                l.add(DeepinTerminalType.class);
                l.add(FootTerminalType.class);
                l.add(LxTerminalType.class);
                l.add(QTerminalType.class);
                l.add(CoolRetroTermTerminalType.class);
                l.add(RatspaceTerminalType.class);
                l.add(WaveTerminalType.Linux.class);
            }
            case OsType.MacOs ignored -> {
                l.add(ITerm2TerminalType.class);
                l.add(KittyTerminalType.MacOs.class);
                l.add(TabbyTerminalType.MacOs.class);
                l.add(WezTerminalType.MacOs.class);
                l.add(GhosttyTerminalType.MacOs.class);
                l.add(WarpTerminalType.MacOs.class);
                l.add(RexTerminalType.class);
                l.add(AlacrittyTerminalType.MacOs.class);
                l.add(MacOsTerminalType.class);
                l.add(WaveTerminalType.MacOs.class);
            }
        }
        l.add(CustomTerminalType.class);
        return l;
    }

    static ExternalTerminalType determineFallbackTerminalToOpen(ExternalTerminalType type, boolean force) {
        if (!force
                && type != null
                && !(type instanceof XShellTerminalType)
                && !(type instanceof MobaXTermTerminalType)
                && !(type instanceof SecureCrtTerminalType)
                && !(type instanceof WaveTerminalType)) {
            return type;
        }

        // Fallback to an available default
        switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> {
                // This should not be wave as all others take precedence
                var def = determineDefault(null);
                // If there's no other terminal available, use a fallback which won't work
                return def instanceof WaveTerminalType ? new XTermTerminalType() : def;
            }
            case OsType.MacOs ignored -> {
                return new MacOsTerminalType();
            }
            case OsType.Windows ignored -> {
                return LocalShell.getDialect() == ShellDialects.CMD
                        ? new CmdTerminalType()
                        : new PowerShellTerminalType();
            }
        }
    }

    static ExternalTerminalType determineDefault(ExternalTerminalType existing) {
        // Check for incompatibility with fallback shell
        if (existing instanceof CmdTerminalType && LocalShell.getDialect() != ShellDialects.CMD) {
            return new PowerShellTerminalType();
        }

        // Verify that our selection is still valid
        if (existing != null && existing.isAvailable()) {
            return existing;
        }

        if (existing == null && AppDistributionType.get() == AppDistributionType.WEBTOP) {
            return new KonsoleTerminalType();
        }

        ExternalTerminalType r = null;
        for (var c : getClasses()) {
            if (c == CustomTerminalType.class) {
                continue;
            }

            var terminalType = (ExternalTerminalType) OptionsChoiceBuilder.createDefaultInstanceForClass(c);
            if (terminalType != null && terminalType.isAvailable()) {
                r = terminalType;
                break;
            }
        }

        // Check if detection failed for some reason
        if (r == null) {
            var def = OsType.ofLocal() == OsType.WINDOWS
                    ? (LocalShell.getDialect() == ShellDialects.CMD
                            ? new CmdTerminalType()
                            : new PowerShellTerminalType())
                    : OsType.ofLocal() == OsType.MACOS ? new MacOsTerminalType() : null;
            r = def;
        }

        return r;
    }

    default String getId() {
        return LombokHelper.getJsonTypeId(getClass());
    }

    @Override
    default ObservableValue<String> toTranslatedString() {
        return AppI18n.observable(getId());
    }

    default TerminalInitFunction additionalInitCommands() {
        return TerminalInitFunction.none();
    }

    TerminalOpenFormat getOpenFormat();

    default String getWebsite() {
        return null;
    }

    default List<WebtopApp> getRequiredWebtopApps() {
        return List.of();
    }

    default boolean supportsSplitView() {
        return false;
    }

    boolean useColoredTitle();

    @Override
    default PrefsCapabilities getCapabilities() {
        var docking = this instanceof TrackableTerminalType ttt && ttt.getDockMode() != TerminalDockMode.UNSUPPORTED;
        var multiplexer = AppPrefs.get().terminalMultiplexer().getValue();
        var usesMultiplexer = multiplexer != null
                && this instanceof TrackableTerminalType
                && AppPrefs.get().preferTerminalTabs().get();
        var tabs = usesMultiplexer || getOpenFormat() != TerminalOpenFormat.NEW_WINDOW;
        var splitPanes = usesMultiplexer ? multiplexer.supportsSplitView() : supportsSplitView();
        return PrefsCapabilities.of(
                OsType.ofLocal() == OsType.WINDOWS ? PrefsCapability.of("terminalCapabilityDocking", PrefsCapability.Type.of(docking)) : null,
                !tabs && this instanceof TrackableTerminalType
                        ? PrefsCapability.of(
                                "terminalCapabilityTabs",
                                "terminalCapabilityTabsMultiplexerDescription",
                                PrefsCapability.Type.UNSUPPORTED)
                        : PrefsCapability.of("terminalCapabilityTabs", PrefsCapability.Type.of(tabs)),
                PrefsCapability.of("terminalCapabilitySplitView", PrefsCapability.Type.of(splitPanes))
        );
    }

    default boolean supportsEscapes() {
        return true;
    }

    default boolean supportsUnicode() {
        return true;
    }

    default boolean shouldClear() {
        return true;
    }

    void launch(TerminalLaunchConfiguration configuration) throws Exception;

    abstract class SimplePathType implements ExternalApplicationType.PathApplication, TrackableTerminalType {

        @Getter
        @JsonIgnore
        private final String executable;

        @JsonIgnore
        private final boolean async;

        public SimplePathType(String executable, boolean async) {
            this.executable = executable;
            this.async = async;
        }

        @Override
        public boolean detach() {
            return async;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            var args = toCommand(configuration);
            launch(args);
        }

        protected abstract CommandBuilder toCommand(TerminalLaunchConfiguration configuration);
    }

    abstract class MultiPathType implements ExternalApplicationType.PathApplication, TrackableTerminalType {

        @Getter
        @JsonIgnore
        private final List<String> executables;

        @JsonIgnore
        private final boolean async;

        @JsonIgnore
        private String executable;

        public MultiPathType(boolean async, List<String> executables) {
            this.executables = executables;
            this.async = async;
        }

        @Override
        public boolean detach() {
            return async;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            var args = toCommand(configuration);
            launch(args);
        }

        @Override
        public String getExecutable() {
            if (executable != null) {
                return executable;
            }

            for (String executable : executables) {
                try (ShellControl pc = LocalShell.getShell()) {
                    if (pc.view().findProgram(executable).isPresent()) {
                        return (this.executable = executable);
                    }
                } catch (Exception e) {
                    ErrorEventFactory.fromThrowable(e).omit().handle();
                }
            }

            return (executable = executables.getFirst());
        }

        protected abstract CommandBuilder toCommand(TerminalLaunchConfiguration configuration);
    }
}
