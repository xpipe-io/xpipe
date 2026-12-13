package io.xpipe.app.editor;

import io.xpipe.app.comp.base.ChoiceComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.ExternalApplicationHelper;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.util.FlatpakCache;
import io.xpipe.app.util.Translatable;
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

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

public interface VsCodeEditorType extends ExternalEditorType {

    private static <T extends VsCodeEditorType> T createDefault(Function<Variant, T> factory) {
        for (var v : Variant.values()) {
            var t = factory.apply(v);
            if (t.isAvailable()) {
                return t;
            }
        }
        return factory.apply(Variant.STANDARD);
    }

    private static <T extends VsCodeEditorType> OptionsBuilder createOptions(
            Property<T> property, Function<Variant, T> factory) {
        var variant = new SimpleObjectProperty<>(property.getValue().getEffectiveVariant());
        return new OptionsBuilder()
                .nameAndDescription("vsCodeVariant")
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
    default String getWebsite() {
        return getEffectiveVariant().getWebsite();
    }

    @Getter
    @AllArgsConstructor
    enum Variant implements Translatable {
        STANDARD(
                "vscode",
                "https://code.visualstudio.com/",
                "Microsoft VS Code",
                "Code.exe",
                "code",
                "com.visualstudio.code",
                "Visual Studio Code"),
        INSIDERS(
                "vscodeInsiders",
                "https://code.visualstudio.com/insiders/",
                "Microsoft VS Code Insiders",
                "Code - Insiders.exe",
                "code-insiders",
                null,
                "Visual Studio Code - Insiders");

        private final String id;
        private final String website;
        private final String windowsDirectory;
        private final String windowsExecutable;
        private final String linuxExecutable;
        private final String linuxFlatpakId;
        private final String macApplicationName;

        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable(id);
        }
    }

    @JsonTypeName("vscode")
    @Value
    @Builder
    @Jacksonized
    class Windows implements ExternalEditorType.WindowsType, VsCodeEditorType {

        @Builder.Default
        Variant variant = Variant.STANDARD;

        @SuppressWarnings("unused")
        static Windows createDefault() {
            return VsCodeEditorType.createDefault(v -> Windows.builder().variant(v).build());
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<Windows> property) {
            return VsCodeEditorType.createOptions(
                    property, v -> Windows.builder().variant(v).build());
        }

        @Override
        public boolean detach() {
            // Launching the exe requires detach
            return LocalShell.getDialect() != ShellDialects.CMD;
        }

        @Override
        public String getExecutable() {
            return getEffectiveVariant().getWindowsExecutable();
        }

        @Override
        public Optional<Path> determineInstallation() {
            var v = getEffectiveVariant();
            return VsCodeWindowsType.findInstallation(v.getWindowsDirectory(), v.getWindowsExecutable());
        }
    }

    @JsonTypeName("vscode")
    @Value
    @Builder
    @Jacksonized
    class Linux implements ExternalApplicationType.LinuxApplication, VsCodeEditorType {

        @Builder.Default
        Variant variant = Variant.STANDARD;

        @SuppressWarnings("unused")
        static Linux createDefault() {
            return VsCodeEditorType.createDefault(v -> Linux.builder().variant(v).build());
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<Linux> property) {
            return VsCodeEditorType.createOptions(
                    property, v -> Linux.builder().variant(v).build());
        }

        @Override
        public String getExecutable() {
            return getEffectiveVariant().getLinuxExecutable();
        }

        @Override
        public String getFlatpakId() {
            return getEffectiveVariant().getLinuxFlatpakId();
        }

        @Override
        public boolean detach() {
            return true;
        }

        @Override
        public List<WebtopApp> getRequiredWebtopApps() {
            return getEffectiveVariant() == Variant.STANDARD ? List.of(WebtopApp.VSCODE) : List.of();
        }

        @Override
        public void launch(Path file) throws Exception {
            var builder = CommandBuilder.of().fixedEnvironment("DONT_PROMPT_WSL_INSTALL", "No_Prompt_please");
            if (ExecutableLookup.isInLocalPath(getExecutable())) {
                builder.addFile(getExecutable());
            } else {
                if (getFlatpakId() == null || FlatpakCache.getApp(getFlatpakId()).isEmpty()) {
                    ExecutableLookup.isInLocalPathOrThrow(toTranslatedString().getValue(), getExecutable());
                }
                builder.add(FlatpakCache.getRunCommand(getFlatpakId()));
            }
            builder.addFile(file.toString());
            ExternalApplicationHelper.startAsync(builder);
        }
    }

    @JsonTypeName("vscode")
    @Value
    @Builder
    @Jacksonized
    class MacOs implements ExternalApplicationType.MacApplication, VsCodeEditorType {

        @Builder.Default
        Variant variant = Variant.STANDARD;

        @SuppressWarnings("unused")
        static MacOs createDefault() {
            return VsCodeEditorType.createDefault(v -> MacOs.builder().variant(v).build());
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<MacOs> property) {
            return VsCodeEditorType.createOptions(
                    property, v -> MacOs.builder().variant(v).build());
        }

        @Override
        public String getApplicationName() {
            return getEffectiveVariant().getMacApplicationName();
        }

        @Override
        public void launch(Path file) throws Exception {
            try (var sc = LocalShell.getShell().start()) {
                sc.executeSimpleCommand(CommandBuilder.of()
                        .add("open", "-a")
                        .addQuoted(getApplicationName())
                        .addFile(file.toString()));
            }
        }
    }
}
