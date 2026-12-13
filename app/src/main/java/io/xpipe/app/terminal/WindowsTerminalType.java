package io.xpipe.app.terminal;

import io.xpipe.app.comp.base.ChoiceComp;
import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppInstallation;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.NativeWinWindowControl;
import io.xpipe.app.util.Translatable;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.databind.node.JsonNodeFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@JsonTypeName("windowsTerminal")
@Value
@Jacksonized
@Builder
public class WindowsTerminalType implements ExternalTerminalType, TrackableTerminalType {

    private static final AtomicInteger windowCounter = new AtomicInteger(101);
    private static final Set<Variant> checkedProfileVariants = ConcurrentHashMap.newKeySet();

    @Getter
    @AllArgsConstructor
    public enum Variant implements Translatable {
        STANDARD(
                "windowsTerminal",
                "Windows Terminal",
                "Microsoft.WindowsTerminal",
                "wt.exe",
                "https://aka.ms/terminal"),
        PREVIEW(
                "windowsTerminalPreview",
                "Windows Terminal Preview",
                "Microsoft.WindowsTerminalPreview",
                "wt.exe",
                "https://aka.ms/terminal-preview"),
        CANARY(
                "windowsTerminalCanary",
                "Windows Terminal Canary",
                "Microsoft.WindowsTerminalCanary",
                "wt.exe",
                "https://devblogs.microsoft.com/commandline/introducing-windows-terminal-canary/"),
        INTELLIGENT(
                "windowsIntelligentTerminal",
                "Windows Intelligent Terminal",
                "Microsoft.IntelligentTerminal",
                "wtai.exe",
                "https://devblogs.microsoft.com/commandline/announcing-intelligent-terminal-version-0-1/");

        private final String id;
        private final String displayName;
        private final String packageName;
        private final String executable;
        private final String website;

        @Override
        public ObservableValue<String> toTranslatedString() {
            return AppI18n.observable(id);
        }

        private Path getPath() {
            return AppSystemInfo.ofWindows()
                    .getLocalAppData()
                    .resolve("Microsoft\\WindowsApps\\" + packageName + "_8wekyb3d8bbwe\\" + executable);
        }

        private Path getConfigFile() {
            return AppSystemInfo.ofWindows()
                    .getLocalAppData()
                    .resolve("Packages\\" + packageName + "_8wekyb3d8bbwe\\LocalState\\settings.json");
        }

        private boolean isInstalled() {
            // The executable is a weird link
            return Files.exists(getPath().getParent());
        }
    }

    @Builder.Default
    Variant variant = Variant.STANDARD;

    @SuppressWarnings("unused")
    static WindowsTerminalType createDefault() {
        for (var v : List.of(Variant.CANARY, Variant.PREVIEW, Variant.STANDARD)) {
            var t = WindowsTerminalType.builder().variant(v).build();
            if (t.isAvailable()) {
                return t;
            }
        }
        return WindowsTerminalType.builder().build();
    }

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<WindowsTerminalType> property) {
        var variant = new SimpleObjectProperty<>(property.getValue().getEffectiveVariant());
        return new OptionsBuilder()
                .nameAndDescription("windowsTerminalVariant")
                .addComp(
                        ChoiceComp.ofTranslatable(variant, Arrays.asList(Variant.values()), false)
                                .maxWidth(600),
                        variant)
                .bind(() -> WindowsTerminalType.builder().variant(variant.get()).build(), property);
    }

    private static String getFixedTitle(String s) {
        var fixedName = s;
        // To fix https://github.com/microsoft/terminal/issues/13264
        fixedName = fixedName.replace(";", "_");
        // The title is parsed with the C runtime argument rules, where a quote or backslashes before a quote
        // could end the title argument early and inject additional arguments
        // This also breaks any file paths with a trailing backwards slash as titles
        fixedName = fixedName.replace("\"", "'").replaceAll("\\\\+$", "");
        return fixedName;
    }

    private static CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        var cmd = CommandBuilder.of();

        if (configuration.isDock()) {
            var dockBounds = TerminalDockHubManager.getDockLaunchBounds();
            if (dockBounds.isPresent()) {
                var b = dockBounds.get();
                cmd.add("--pos").addQuoted(b.getX() + "," + b.getY());

                // The size is given in cells, so estimate it from the default font Cascadia Mono 12pt.
                // The dock fixes the exact pixel size afterward, this only reduces the visible resize
                var scale = AppDisplayScale.getScreenScale();
                var cellW = Math.max(1, Math.round(9.4 * scale));
                var cellH = Math.max(1, Math.round(18.6 * scale));
                // Horizontal: 2x8 padding and the scrollbar, vertical: the tab bar and 2x8 padding
                var cols = (int) ((b.getW() - 32 * scale) / cellW);
                var rows = (int) ((b.getH() - 56 * scale) / cellH);
                if (cols > 0 && rows > 0) {
                    cmd.add("--size").addQuoted(cols + "," + rows);
                }
            } else {
                var bounds = NativeWinWindowControl.MAIN_WINDOW.getBounds();
                cmd.add("--pos").addQuoted(bounds.getX() + "," + (bounds.getY() + 20));
            }
        }

        // Start from high window index to guarantee that xpipe uses its own window
        cmd.addIf(configuration.isPreferTabs(), "-w", "100", "nt")
                .addIf(!configuration.isPreferTabs(), "-w", "" + windowCounter.getAndIncrement());

        if (configuration.getColor() != null) {
            cmd.add("--tabColor").addQuoted(configuration.getColor().toHexString());
        }

        // We assume that all scripts are located in the same dir
        var spaces =
                configuration.getPanes().getFirst().getScriptFile().toString().contains(" ");
        var splitIterator = AppPrefs.get().terminalSplitStrategy().getValue().iterator();
        for (int i = 0; i < configuration.getPanes().size(); i++) {
            splitIterator.next();

            var pane = configuration.getPanes().get(i);
            var scriptFile = spaces
                    ? pane.getScriptFile().getFileName()
                    : pane.getScriptFile().toString();
            var scriptOpenCommand = pane.getScriptDialect().getOpenScriptCommand(scriptFile);
            if (i > 0) {
                cmd.add(sc -> ShellDialects.isPowershell(sc) ? "`;" : ";");
                cmd.add("sp");
                // The names are not intuitive
                cmd.addIf(
                        splitIterator.getSplitDirection() == TerminalSplitStrategy.SplitDirection.VERTICAL,
                        "--horizontal");
                cmd.addIf(
                        splitIterator.getSplitDirection() == TerminalSplitStrategy.SplitDirection.HORIZONTAL,
                        "--vertical");
            }
            cmd.add("--title").addLiteral(getFixedTitle(configuration.getColoredTitle()));
            cmd.add("--profile").addQuoted("{021eff0f-b38a-45f9-895d-41467e9d510f}");
            cmd.add(scriptOpenCommand);

            if (configuration.getPanes().size() > 1) {
                var targetPaneIndex = splitIterator.getTargetPaneIndex();
                cmd.add(sc -> ShellDialects.isPowershell(sc) ? "`;" : ";");
                cmd.add("mf", targetPaneIndex == 0 ? "first" : "previousInOrder");
                if (targetPaneIndex > 0) {
                    cmd.add(sc -> ShellDialects.isPowershell(sc) ? "`;" : ";");
                    cmd.add("mf");
                    cmd.add("previousInOrder");
                }
            }
        }
        return cmd;
    }

    private Variant getEffectiveVariant() {
        return variant != null ? variant : Variant.STANDARD;
    }

    @Override
    public boolean supportsSplitView() {
        return true;
    }

    @Override
    public TerminalDockMode getDockMode() {
        return TerminalDockMode.BORDERLESS;
    }

    private void checkProfile() {
        var variant = getEffectiveVariant();
        if (checkedProfileVariants.contains(variant)) {
            return;
        }

        // Each variant has its own config file, and the file might have been reset, so check the actual file contents
        var configFile = variant.getConfigFile();
        if (!Files.exists(configFile)) {
            return;
        }
        checkedProfileVariants.add(variant);

        // Change this condition to force an upgrade of older existing profiles
        var outdated = false;

        var uuid = "{021eff0f-b38a-45f9-895d-41467e9d510f}";
        var config = JacksonMapper.getDefault().readTree(configFile.toFile());
        var profiles = config.withObjectProperty("profiles").withArrayProperty("list");
        for (int i = 0; i < profiles.size(); i++) {
            var profile = profiles.get(i);
            var profileId = profile.get("guid");
            if (profileId != null && profileId.asString().equals(uuid)) {
                if (!outdated) {
                    return;
                }

                profiles.remove(i);
                break;
            }
        }

        var newProfile = JsonNodeFactory.instance.objectNode();
        newProfile.put("guid", uuid);
        newProfile.put("hidden", false);
        newProfile.put("name", "XPipe");
        newProfile.put("closeOnExit", "always");
        newProfile.put("suppressApplicationTitle", true);
        // To make docking a better experience
        newProfile.put("showTabsInTitlebar", true);
        newProfile.putNull("startingDirectory");
        newProfile.put("elevate", false);
        if (!AppProperties.get().isDevelopmentEnvironment()) {
            var logoFile = AppInstallation.ofCurrent().getLogoPath();
            newProfile.put("icon", logoFile.toString());
        }
        profiles.add(newProfile);
        JacksonMapper.getDefault().writeValue(configFile.toFile(), config);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    public boolean useColoredTitle() {
        return false;
    }

    @Override
    public String getWebsite() {
        return getEffectiveVariant().getWebsite();
    }

    @Override
    public boolean isAvailable() {
        var v = getEffectiveVariant();
        if (v.isInstalled()) {
            return true;
        }

        if (v != Variant.STANDARD) {
            return false;
        }

        try (var pc = LocalShell.getShell()) {
            return pc.view().findProgram(v.getExecutable()).isPresent();
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
            return false;
        }
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        var v = getEffectiveVariant();
        if (v != Variant.STANDARD && !v.isInstalled()) {
            throw ErrorEventFactory.expected(
                    new IllegalArgumentException(v.getDisplayName() + " is not installed at " + v.getPath()));
        }

        checkProfile();
        try (var sc = LocalShell.getShell().start()) {
            var exec = v == Variant.STANDARD
                    ? sc.view().findProgram("wt").orElse(FilePath.of(v.getPath()))
                    : FilePath.of(v.getPath());
            var firstScriptFile = configuration.getPanes().getFirst().getScriptFile();
            var spaces = firstScriptFile.toString().contains(" ");

            if (spaces) {
                var wd = sc.view().pwd();
                sc.command(CommandBuilder.of().addFile(exec).add(toCommand(configuration)))
                        .withWorkingDirectory(firstScriptFile.getParent())
                        .execute();
                sc.view().cd(wd);
            } else {
                sc.command(CommandBuilder.of().addFile(exec).add(toCommand(configuration)))
                        .execute();
            }
        }
    }
}
