package io.xpipe.app.comp.base;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.identity.SshIdentityStrategy;
import io.xpipe.app.issue.ErrorAction;
import io.xpipe.app.issue.ErrorEvent;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorageSyncHandler;
import io.xpipe.app.storage.DataStoreAccessScope;
import io.xpipe.app.util.AsktextAlert;
import io.xpipe.app.util.ContextualFileReference;
import io.xpipe.app.util.FilePath;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Value;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

@Value
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ContextualFileReferenceSync {

    public static ContextualFileReferenceSync of(
            Path dir, Function<Path, String> fileName, Supplier<DataStoreAccessScope> scope) {
        return new ContextualFileReferenceSync(
                dir,
                path -> {
                    String name = fileName.apply(path);
                    while (true) {
                        var target = dir.resolve(name);
                        if (Files.exists(target)) {
                            var replace = new AtomicBoolean(false);
                            var rename = new AtomicBoolean(false);
                            var event = ErrorEventFactory.fromMessage(AppI18n.get("syncFileExists", target))
                                    .customAction(new ErrorAction() {
                                        @Override
                                        public String getName() {
                                            return AppI18n.get("replaceFile");
                                        }

                                        @Override
                                        public String getDescription() {
                                            return AppI18n.get("replaceFileDescription");
                                        }

                                        @Override
                                        public boolean handle(ErrorEvent event) {
                                            replace.set(true);
                                            return true;
                                        }
                                    })
                                    .customAction(new ErrorAction() {
                                        @Override
                                        public String getName() {
                                            return AppI18n.get("renameFile");
                                        }

                                        @Override
                                        public String getDescription() {
                                            return AppI18n.get("renameFileDescription");
                                        }

                                        @Override
                                        public boolean handle(ErrorEvent event) {
                                            rename.set(true);
                                            return true;
                                        }
                                    });
                            event.expected();
                            event.handle();

                            if (rename.get()) {
                                var newName = AsktextAlert.query(AppI18n.get("newFileName"), name);
                                if (newName.isEmpty()) {
                                    continue;
                                }

                                name = newName.get();
                                continue;
                            }

                            if (replace.get()) {
                                return target;
                            } else {
                                return null;
                            }
                        }

                        return target;
                    }
                },
                scope);
    }

    Path targetDir;
    UnaryOperator<Path> targetLocation;
    Supplier<DataStoreAccessScope> scope;

    // Returns the location of the synced file if it was synced
    public Optional<FilePath> syncFile(FilePath file) {
        if (!DataStorageSyncHandler.getInstance().supportsSync()) {
            PlatformThread.runLaterIfNeeded(() -> {
                AppLayoutModel.get().selectSettings();
                AppPrefs.get().selectCategory("vaultSync");
            });
            return Optional.empty();
        }

        if (file == null || ContextualFileReference.of(file).isInDataDirectory()) {
            return Optional.empty();
        }

        try {
            var rawSource = file.asLocalPathIfPossible();
            if (rawSource.isEmpty() || !Files.exists(rawSource.get())) {
                ErrorEventFactory.fromMessage("Unable to resolve local file path " + file)
                        .expected()
                        .handle();
                return Optional.empty();
            }

            var source = rawSource.get();
            var target = targetLocation.apply(source);
            if (target == null) {
                return Optional.empty();
            }

            var shouldCopy = AppDialog.confirm("confirmGitShare");
            if (!shouldCopy) {
                return Optional.empty();
            }

            var handler = DataStorageSyncHandler.getInstance();
            var syncedTarget = handler.addDataFile(source, target, scope.get());

            var sourceBase = source.toString().endsWith(".pem")
                    ? Path.of(source.toString().substring(0, source.toString().length() - 4))
                    : source;

            // The key might have been renamed on a conflict,
            // so place the related files next to it with a matching name
            var targetBase = syncedTarget.toString().endsWith(".pem")
                    ? Path.of(syncedTarget
                            .toString()
                            .substring(0, syncedTarget.toString().length() - 4))
                    : syncedTarget;

            // Copy the public key that the lookup would use to where the lookup checks first for the synced key.
            // The candidates can't be paired up, as a renamed target might have a different extension
            var pubSource = SshIdentityStrategy.getPublicKeyPathCandidates(FilePath.of(source)).stream()
                    .map(FilePath::asLocalPath)
                    .filter(Files::exists)
                    .findFirst();
            if (pubSource.isPresent()) {
                var pubTarget = SshIdentityStrategy.getPublicKeyPath(FilePath.of(syncedTarget))
                        .asLocalPath();
                handler.addDataFile(pubSource.get(), pubTarget, scope.get());
            }

            var ppkSource = Path.of(sourceBase + ".ppk");
            if (Files.exists(ppkSource)) {
                var ppkTarget = Path.of(targetBase + ".ppk");
                handler.addDataFile(ppkSource, ppkTarget, scope.get());
            }

            return Optional.of(FilePath.of(syncedTarget));
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return Optional.empty();
        }
    }

    public List<ContextualFileReferenceChoiceComp.PreviousFileReference> getExistingFiles() {
        var files = new ArrayList<ContextualFileReferenceChoiceComp.PreviousFileReference>();
        DataStorageSyncHandler.getInstance().getSavedDataFiles().forEach(path -> {
            if (!path.startsWith(targetDir)) {
                return;
            }

            // These are only synced alongside a private key
            var name = path.getFileName().toString();
            if (name.endsWith(".pub") || name.endsWith(".ppk")) {
                return;
            }

            files.add(new ContextualFileReferenceChoiceComp.PreviousFileReference(name + " (Git)", path));
        });
        return files;
    }
}
