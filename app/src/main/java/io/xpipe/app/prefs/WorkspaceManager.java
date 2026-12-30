package io.xpipe.app.prefs;

import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppRestart;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.util.AtomicFileWriter;
import io.xpipe.app.util.DesktopHelper;
import io.xpipe.app.util.DesktopShortcuts;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.LicenseProvider;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import lombok.Getter;
import org.apache.commons.io.FileUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.type.TypeFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

public class WorkspaceManager {

    @Getter
    private final ObservableList<WorkspaceEntry> workspaces = FXCollections.observableArrayList();

    @Getter
    private WorkspaceEntry current;

    private void load() {
        var file = AppProperties.get().getDefaultReleaseDataDir().resolve("workspaces.json");
        if (Files.exists(file)) {
            try {
                var type =
                        TypeFactory.createDefaultInstance().constructType(new TypeReference<List<WorkspaceEntry>>() {});
                List<WorkspaceEntry> parsed = JacksonMapper.getDefault().readValue(file.toFile(), type);
                for (WorkspaceEntry workspace : parsed) {
                    // Keep workspaces with directories that are currently not available, e.g. on unmounted drives
                    if (workspace.getName() == null || workspace.getDir() == null) {
                        continue;
                    }
                    workspace.setAvailable(Files.exists(workspace.getDir()));
                    workspaces.add(workspace);
                }
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).expected().handle();
                FileUtils.deleteQuietly(file.toFile());
            }
        }

        var d = AppProperties.get().getDataDir();
        var existing = workspaces.stream()
                .filter(workspace -> workspace.getDir()
                        .toAbsolutePath()
                        .normalize()
                        .equals(d.toAbsolutePath().normalize()))
                .findFirst();
        if (existing.isEmpty()) {
            var name = d.getFileName().toString().equals(".xpipe")
                    ? "Default"
                    : d.getFileName().toString().equals(".xpipe-ptb")
                            ? "PTB"
                            : d.getFileName().toString();
            current = new WorkspaceEntry(name, d, true);
            workspaces.addFirst(current);
        } else {
            current = existing.get();
        }
    }

    private void save() {
        if (AppProperties.get().getRunMode().isUnattended()
                || AppProperties.get().isTest()
                || workspaces.isEmpty()
                || !Files.exists(AppProperties.get().getDefaultReleaseDataDir())) {
            return;
        }

        try {
            var file = AppProperties.get().getDefaultReleaseDataDir().resolve("workspaces.json");
            AtomicFileWriter.write(file, temp -> JacksonMapper.getDefault().writeValue(temp.toFile(), List.copyOf(workspaces)));
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).expected().handle();
        }
    }

    public void addWorkspace(String name, Path dir) {
        var normalized = dir.toAbsolutePath().normalize();
        // The current data dir is always part of the list, so this also prevents reusing it
        var exists = workspaces.stream()
                .anyMatch(w -> w.getDir().toAbsolutePath().normalize().equals(normalized));
        if (exists) {
            throw ErrorEventFactory.expected(
                    new IllegalArgumentException("A workspace with the directory " + dir + " already exists"));
        }

        workspaces.add(new WorkspaceEntry(name, normalized, true));
        save();

        try {
            var file = DesktopShortcuts.createOpen(
                    name,
                    "open -d \"" + normalized + "\" --accept-eula",
                    "-Dio.xpipe.app.dataDir=\"" + normalized + "\" -Dio.xpipe.app.acceptEula=true");
            showConfirmModal(file, normalized);
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).expected().handle();
        }
    }

    public void removeWorkspace(WorkspaceEntry workspace, boolean deleteDirectory) {
        if (current.equals(workspace)) {
            return;
        }

        workspaces.remove(workspace);
        save();

        // Only delete the data if the user confirmed that, the directory might have become available since then
        var dir = workspace.getDir();
        if (!deleteDirectory || !canDeleteDirectory(dir)) {
            return;
        }

        ThreadHelper.runAsync(() -> {
            try {
                FileUtils.deleteDirectory(dir.toFile());
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).expected().handle();
            }
        });
    }

    private boolean canDeleteDirectory(Path dir) {
        if (!Files.isDirectory(dir)) {
            return false;
        }

        // Never delete the default data dir, which also contains the workspace list, or any parent of an active dir
        var normalized = dir.toAbsolutePath().normalize();
        var defaultDir = AppProperties.get().getDefaultReleaseDataDir().toAbsolutePath().normalize();
        if (defaultDir.startsWith(normalized)
                || current.getDir().toAbsolutePath().normalize().startsWith(normalized)) {
            return false;
        }

        // Only delete directories that actually look like a data directory
        return Files.isDirectory(dir.resolve("storage"))
                || Files.isDirectory(dir.resolve("settings"))
                || Files.isDirectory(dir.resolve("logs"));
    }

    public void open(WorkspaceEntry workspace) {
        if (current.equals(workspace) || !workspace.isAvailable()) {
            return;
        }

        AppRestart.restart(workspace.getDir());
    }

    private static WorkspaceManager INSTANCE;

    public static WorkspaceManager get() {
        return INSTANCE;
    }

    public static void init() {
        INSTANCE = new WorkspaceManager();
        INSTANCE.load();
    }

    public static void reset() {
        INSTANCE.save();
        INSTANCE = null;
    }

    public void show() {
        LicenseProvider.get().getFeature("workspaces").throwIfUnsupported();

        var base = AppProperties.get().getDataDir().toString();
        var name = new SimpleObjectProperty<>("new-workspace");
        var path = new SimpleObjectProperty<>(base + "-new-workspace");
        name.subscribe((v) -> {
            if (v != null && path.get() != null && path.get().startsWith(base)) {
                var newPath = path.get().substring(0, base.length()) + "-"
                        + v.replaceAll(" ", "-").toLowerCase(Locale.ROOT);
                path.set(newPath);
            }
        });
        var content = new OptionsBuilder()
                .nameAndDescription("workspaceName")
                .addString(name)
                .nameAndDescription("workspacePath")
                .addString(path)
                .buildComp()
                .prefWidth(500);
        var modal = ModalOverlay.of("workspaceCreationAlertTitle", content);
        modal.addButton(ModalButton.ok(() -> {
            ThreadHelper.runFailableAsync(() -> {
                if (name.get() == null || path.get() == null) {
                    return;
                }

                addWorkspace(name.get(), Path.of(path.get()));
            });
        }));
        modal.show();
    }

    private void showConfirmModal(Path shortcut, Path workspaceDir) {
        var modal = ModalOverlay.of(
                "workspaceRestartTitle", AppDialog.dialogText(AppI18n.observable("workspaceRestartContent")));
        modal.addButton(new ModalButton(
                "browseShortcut",
                () -> {
                    DesktopHelper.browseFileInDirectory(shortcut);
                },
                false,
                false));
        modal.addButton(new ModalButton(
                "restart",
                () -> {
                    AppRestart.restart(workspaceDir);
                },
                true,
                true));
        modal.show();
    }
}
