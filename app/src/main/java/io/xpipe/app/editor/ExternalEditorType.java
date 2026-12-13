package io.xpipe.app.editor;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.prefs.ExternalApplicationHelper;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.prefs.PrefsValue;
import io.xpipe.app.process.*;
import io.xpipe.app.util.FlatpakCache;
import io.xpipe.app.util.LombokHelper;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.Translatable;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.value.ObservableValue;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import lombok.AllArgsConstructor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface ExternalEditorType extends PrefsValue, Translatable {

    private static List<Class<?>> getPlatformClasses() {
        var l = new ArrayList<Class<?>>();
        switch (OsType.ofLocal()) {
            case OsType.Windows ignored -> {
                l.add(ZedEditorType.Windows.class);
                l.add(VsCodeEditorType.Windows.class);
                l.add(VsCodiumEditorType.Windows.class);
                l.add(NotepadPlusPlusEditorType.class);
                l.add(NotepadEditorType.class);
                l.add(NeovimEditorType.Windows.class);
                l.add(AntigravityEditorType.Windows.class);
                l.add(VoidEditorType.Windows.class);
                l.add(CursorEditorType.Windows.class);
                l.add(WindsurfEditorType.Windows.class);
                l.add(TraeEditorType.Windows.class);
                l.add(KiroEditorType.Windows.class);
            }
            case OsType.Linux ignored -> {
                l.add(ZedEditorType.Linux.class);
                l.add(VsCodeEditorType.Linux.class);
                l.add(KateEditorType.class);
                l.add(GeditEditorType.class);
                l.add(NeovimEditorType.Linux.class);
                l.add(PlumaEditorType.class);
                l.add(LeafpadEditorType.class);
                l.add(MousepadEditorType.class);
                l.add(GnomeTextEditorType.class);
                l.add(CosmicEditEditorType.class);
                l.add(AntigravityEditorType.Linux.class);
                l.add(WindsurfEditorType.Linux.class);
                l.add(KiroEditorType.Linux.class);
                l.add(VsCodiumEditorType.Linux.class);
                l.add(CursorEditorType.Linux.class);
                l.add(WestonEditorType.class);
            }
            case OsType.MacOs ignored -> {
                l.add(ZedEditorType.MacOs.class);
                l.add(VsCodeEditorType.MacOs.class);
                l.add(VsCodiumEditorType.MacOs.class);
                l.add(BbEditEditorType.class);
                l.add(SublimeEditorType.class);
                l.add(TextEditEditorType.class);
                l.add(NeovimEditorType.MacOs.class);
                l.add(AntigravityEditorType.MacOs.class);
                l.add(VoidEditorType.MacOs.class);
                l.add(CursorEditorType.MacOs.class);
                l.add(WindsurfEditorType.MacOs.class);
                l.add(KiroEditorType.MacOs.class);
                l.add(TraeEditorType.MacOs.class);
            }
        }
        return l;
    }

    static List<Class<?>> getClasses() {
        var l = getPlatformClasses();
        l.add(FleetEditorType.class);
        l.add(IntellijEditorType.class);
        l.add(PycharmEditorType.class);
        l.add(WebstormEditorType.class);
        l.add(ClionEditorType.class);
        l.add(CustomEditorType.class);
        return l;
    }

    static ExternalEditorType determineDefault(ExternalEditorType existing) {
        // Verify that our selection is still valid
        if (existing != null && existing.isAvailable()) {
            return existing;
        }

        for (var c : getPlatformClasses()) {
            var editor = (ExternalEditorType) OptionsChoiceBuilder.createDefaultInstanceForClass(c);
            if (editor.isAvailable()) {
                return editor;
            }
        }

        return switch (OsType.ofLocal()) {
            case OsType.Windows ignored -> new NotepadEditorType();
            case OsType.Linux ignored -> null;
            case OsType.MacOs ignored -> new TextEditEditorType();
        };
    }

    default String getId() {
        return LombokHelper.getJsonTypeId(getClass());
    }

    @Override
    default ObservableValue<String> toTranslatedString() {
        return AppI18n.observable(getId());
    }

    String getWebsite();

    void launch(Path file) throws Exception;

    default List<WebtopApp> getRequiredWebtopApps() {
        return List.of();
    }

    interface WindowsType extends ExternalApplicationType.WindowsType, ExternalEditorType {

        @Override
        default void launch(Path file) throws Exception {
            var location = findExecutable();
            var builder = CommandBuilder.of().addFile(location.toString()).addFile(file.toString());
            if (detach()) {
                ExternalApplicationHelper.startAsync(builder);
            } else {
                LocalShell.getShell().command(builder).execute();
            }
        }
    }

    @AllArgsConstructor
    abstract class VsCodeWindowsType implements WindowsType {

        @JsonIgnore
        private final String link;

        @JsonIgnore
        private final String dirName;

        @JsonIgnore
        private final String exeName;

        @Override
        public boolean detach() {
            // Launching the exe requires detach
            return LocalShell.getDialect() != ShellDialects.CMD;
        }

        @Override
        public String getExecutable() {
            return exeName;
        }

        static Optional<Path> findInstallation(String dirName, String exeName) {
            // Check the executable itself, as a per-user directory without it would hide a system-wide installation
            var perUser = AppSystemInfo.ofWindows().getLocalAppData().resolve("Programs", dirName, exeName);
            if (Files.exists(perUser)) {
                return Optional.of(perUser);
            }

            var systemWide = AppSystemInfo.ofWindows().getProgramFiles().resolve(dirName, exeName);
            return Optional.of(systemWide).filter(Files::exists);
        }

        @Override
        public Optional<Path> determineInstallation() {
            return findInstallation(dirName, exeName);
        }

        @Override
        public String getWebsite() {
            return link;
        }
    }

    abstract class MacOsEditor implements ExternalApplicationType.MacApplication, ExternalEditorType {

        @JsonIgnore
        private final String appName;

        @JsonIgnore
        private final String website;

        public MacOsEditor(String appName, String website) {
            this.appName = appName;
            this.website = website;
        }

        @Override
        public String getWebsite() {
            return website;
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

        @Override
        public String getApplicationName() {
            return appName;
        }
    }

    abstract class GenericPathType implements ExternalApplicationType.PathApplication, ExternalEditorType {

        @JsonIgnore
        private final String executable;

        @JsonIgnore
        private final boolean async;

        @JsonIgnore
        private final String website;

        public GenericPathType(String executable, boolean async, String website) {
            this.executable = executable;
            this.async = async;
            this.website = website;
        }

        @Override
        public String getWebsite() {
            return website;
        }

        @Override
        public void launch(Path file) throws Exception {
            var builder = CommandBuilder.of().addFile(getExecutable()).addFile(file.toString());
            if (detach()) {
                ExternalApplicationHelper.startAsync(builder);
            } else {
                LocalShell.getShell().executeSimpleCommand(builder);
            }
        }

        @Override
        public String getExecutable() {
            return executable;
        }

        @Override
        public boolean detach() {
            return async;
        }
    }

    abstract class LinuxPathType extends GenericPathType {

        public LinuxPathType(String executable, String website) {
            super(executable, true, website);
        }
    }

    abstract class LinuxType extends GenericPathType implements ExternalApplicationType.LinuxApplication {

        @JsonIgnore
        private final String flatpakId;

        public LinuxType(String executable, String website, String flatpakId) {
            super(executable, true, website);
            this.flatpakId = flatpakId;
        }

        @Override
        public void launch(Path file) throws Exception {
            if (ExecutableLookup.isInLocalPath(getExecutable())) {
                var builder = CommandBuilder.of().add(getExecutable()).addFile(file.toString());
                if (detach()) {
                    ExternalApplicationHelper.startAsync(builder);
                } else {
                    LocalShell.getShell().command(builder).execute();
                }
            } else {
                if (flatpakId == null || FlatpakCache.getApp(flatpakId).isEmpty()) {
                    ExecutableLookup.isInPathOrThrow(LocalShell.getShell(), getExecutable());
                }

                var builder = FlatpakCache.getRunCommand(getFlatpakId()).addFile(file.toString());
                ExternalApplicationHelper.startAsync(builder);
            }
        }

        @Override
        public String getFlatpakId() {
            return flatpakId;
        }
    }
}
