package io.xpipe.app.terminal;

import io.xpipe.app.comp.base.ChoiceComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.*;
import io.xpipe.app.util.*;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

public interface WarpTerminalType extends ExternalTerminalType, TrackableTerminalType {

    private static <T extends WarpTerminalType> T createDefault(Function<Variant, T> factory) {
        for (var v : Variant.values()) {
            var t = factory.apply(v);
            if (t.isAvailable()) {
                return t;
            }
        }
        return factory.apply(Variant.STANDARD);
    }

    private static <T extends WarpTerminalType> OptionsBuilder createOptions(
            Property<T> property, Function<Variant, T> factory) {
        var variant = new SimpleObjectProperty<>(property.getValue().getEffectiveVariant());
        return new OptionsBuilder()
                .nameAndDescription("warpVariant")
                .addComp(
                        ChoiceComp.ofTranslatable(variant, Arrays.asList(Variant.values()), false)
                                .maxWidth(600),
                        variant)
                .bind(() -> factory.apply(variant.get()), property);
    }

    Variant getVariant();

    default Variant getEffectiveVariant() {
        return getVariant() != null ? getVariant() : Variant.STANDARD;
    }

    @Override
    default TerminalInitFunction additionalInitCommands() {
        return TerminalInitFunction.of(sc -> {
            if (sc.getShellDialect() == ShellDialects.ZSH) {
                return "printf '\\eP$f{\"hook\": \"SourcedRcFileForWarp\", \"value\": { \"shell\": \"zsh\"}}\\x9c'";
            }
            if (sc.getShellDialect() == ShellDialects.BASH) {
                return "printf '\\eP$f{\"hook\": \"SourcedRcFileForWarp\", \"value\": { \"shell\": \"bash\"}}\\x9c'";
            }
            if (sc.getShellDialect() == ShellDialects.FISH) {
                return "printf '\\eP$f{\"hook\": \"SourcedRcFileForWarp\", \"value\": { \"shell\": \"fish\"}}\\x9c'";
            }
            return null;
        });
    }

    @Override
    default String getWebsite() {
        return "https://www.warp.dev/";
    }

    @Override
    default boolean useColoredTitle() {
        return true;
    }

    @Override
    default boolean shouldClear() {
        return false;
    }

    @Override
    default TerminalOpenFormat getOpenFormat() {
        // Warp always opens the new separate window, so we don't want to use it in the file browser for docking
        // Just say that we don't support new windows, that way it doesn't dock
        return TerminalOpenFormat.TABBED;
    }

    @Getter
    @AllArgsConstructor
    enum Variant implements Translatable {
        STANDARD("warp", "Warp", "warp", "Warp", "warp-terminal"),
        PREVIEW("warpPreview", "Warp Preview", "warppreview", "WarpPreview", "warp-terminal-preview");

        private final String id;
        private final String displayName;
        private final String scheme;
        private final String macApplicationName;
        private final String linuxDirectoryName;

        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable(id);
        }
    }

    @JsonTypeName("warp")
    @Value
    @Builder
    @Jacksonized
    class Windows implements WarpTerminalType {

        @Builder.Default
        Variant variant = Variant.STANDARD;

        @SuppressWarnings("unused")
        static Windows createDefault() {
            return WarpTerminalType.createDefault(v -> Windows.builder().variant(v).build());
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<Windows> property) {
            return WarpTerminalType.createOptions(
                    property, v -> Windows.builder().variant(v).build());
        }

        @Override
        public boolean isAvailable() {
            // The uninstaller leaves the protocol handler key behind
            var command = WindowsRegistry.local()
                    .readStringValueIfPresent(
                            WindowsRegistry.HKEY_CURRENT_USER,
                            "Software\\Classes\\" + getEffectiveVariant().getScheme() + "\\shell\\open\\command",
                            null);
            if (command.isEmpty()) {
                return false;
            }

            try {
                var split = command.get().split("\"");
                return split.length > 1 && Files.exists(Path.of(split[1]));
            } catch (InvalidPathException ignored) {
                return false;
            }
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            var v = getEffectiveVariant();
            if (!isAvailable()) {
                throw ErrorEventFactory.expected(new IllegalStateException(v.getDisplayName() + " is not installed"));
            }

            var pane = configuration.single();
            try (var sc = LocalShell.getShell().start()) {
                var command = pane.getScriptDialect().getSetEnvironmentVariableCommand("PSModulePath", "")
                        + "\n"
                        + pane.getScriptDialect()
                                .runScriptCommand(sc, pane.getScriptFile().toString());

                // Move to subdir as Warp tries to index the parent dir, which would be temp in this case
                var scriptFile = ScriptHelper.createExecScript(pane.getScriptDialect(), sc, command);
                var movedScriptFile = AppLocalTemp.getLocalTempDataDirectory("warp").resolve(scriptFile.getFileName());
                Files.createDirectories(movedScriptFile.getParent());
                Files.move(scriptFile.asLocalPath(), movedScriptFile);

                var scriptArg = URLEncoder.encode(movedScriptFile.toString(), StandardCharsets.UTF_8);
                var action = configuration.isPreferTabs() ? "new_tab" : "new_window";
                DesktopHelper.openAssociatedApplication(v.getScheme() + "://action/" + action + "?path=" + scriptArg);
            }
        }
    }

    @JsonTypeName("warp")
    @Value
    @Builder
    @Jacksonized
    class Linux implements WarpTerminalType {

        @Builder.Default
        Variant variant = Variant.STANDARD;

        @SuppressWarnings("unused")
        static Linux createDefault() {
            return WarpTerminalType.createDefault(v -> Linux.builder().variant(v).build());
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<Linux> property) {
            return WarpTerminalType.createOptions(
                    property, v -> Linux.builder().variant(v).build());
        }

        @Override
        public List<WebtopApp> getRequiredWebtopApps() {
            return List.of(WebtopApp.WARP);
        }

        @Override
        public int getProcessHierarchyOffset() {
            return 2;
        }

        @Override
        public boolean isAvailable() {
            return Files.exists(Path.of("/opt/warpdotdev", getEffectiveVariant().getLinuxDirectoryName()));
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) {
            // Without an install, the url is passed to whatever handles it or silently dropped
            if (!isAvailable()) {
                throw ErrorEventFactory.expected(
                        new IllegalStateException(getEffectiveVariant().getDisplayName() + " is not installed"));
            }

            var pane = configuration.single();
            var scriptArg = URLEncoder.encode(pane.getScriptFile().toString(), StandardCharsets.UTF_8);
            var action = configuration.isPreferTabs() ? "new_tab" : "new_window";
            DesktopHelper.openAssociatedApplication(
                    getEffectiveVariant().getScheme() + "://action/" + action + "?path=" + scriptArg);
        }
    }

    @JsonTypeName("warp")
    @Value
    @Builder
    @Jacksonized
    class MacOs implements ExternalApplicationType.MacApplication, WarpTerminalType {

        @Builder.Default
        Variant variant = Variant.STANDARD;

        @SuppressWarnings("unused")
        static MacOs createDefault() {
            return WarpTerminalType.createDefault(v -> MacOs.builder().variant(v).build());
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<MacOs> property) {
            return WarpTerminalType.createOptions(
                    property, v -> MacOs.builder().variant(v).build());
        }

        @Override
        public int getProcessHierarchyOffset() {
            return 2;
        }

        @Override
        public void launch(TerminalLaunchConfiguration configuration) throws Exception {
            if (!isAvailable()) {
                throw ErrorEventFactory.expected(
                        new IllegalStateException(getEffectiveVariant().getDisplayName() + " is not installed"));
            }

            LocalShell.getShell()
                    .executeSimpleCommand(CommandBuilder.of()
                            .add("open", "-a")
                            .addQuoted(getApplicationName() + ".app")
                            .addFile(configuration.single().getScriptFile()));
        }

        @Override
        public String getApplicationName() {
            return getEffectiveVariant().getMacApplicationName();
        }
    }
}
