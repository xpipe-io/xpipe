package io.xpipe.app.core;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.util.ThreadHelper;

import lombok.Getter;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.BiConsumer;

import static java.nio.file.StandardWatchEventKinds.*;

public class AppFileWatcher {

    private static AppFileWatcher INSTANCE;

    private final Set<WatchedDirectory> watchedDirectories = new CopyOnWriteArraySet<>();
    private WatchService watchService;
    private Thread watcherThread;
    private boolean active;

    public static AppFileWatcher getInstance() {
        return INSTANCE;
    }

    public static void init() {
        INSTANCE = new AppFileWatcher();
        INSTANCE.startWatcher();
    }

    public static void reset() {
        INSTANCE.stopWatcher();
        INSTANCE = null;
    }

    public void startWatchersInDirectories(List<Path> dirs, BiConsumer<Path, WatchEvent.Kind<Path>> listener) {
        // Check in case initialization failed
        if (watchService == null) {
            return;
        }

        dirs.forEach(d -> watchedDirectories.add(new WatchedDirectory(d, listener)));
    }

    private void startWatcher() {
        try {
            watchService = FileSystems.getDefault().newWatchService();
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(
                            "Unable to initialize file watcher. Watching and updating files in the file browser will be unavailable.",
                            e)
                    .expected()
                    .handle();
            return;
        }

        active = true;
        watcherThread = ThreadHelper.createPlatformThread("file watcher", true, () -> {
            while (active) {
                WatchKey key;
                try {
                    key = AppFileWatcher.this.watchService.take();
                    // Always reset, even if no watched directory claims the key, as it is otherwise never queued again
                    try {
                        var dir = (Path) key.watchable();
                        var events = key.pollEvents();
                        for (var wd : watchedDirectories) {
                            wd.update(dir, events);
                        }
                    } finally {
                        key.reset();
                    }
                } catch (ClosedWatchServiceException | InterruptedException ex) {
                    // Exit loop if watch service is closed
                    break;
                } catch (Exception ex) {
                    // Catch all other exceptions to not terminate this thread if an error occurs!
                    ErrorEventFactory.fromThrowable(ex).handle();
                }
            }
        });
        watcherThread.start();
    }

    private void stopWatcher() {
        // Check in case initialization failed
        if (watchService == null) {
            return;
        }

        active = false;
        watchedDirectories.clear();

        try {
            watchService.close();
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
        }

        try {
            watcherThread.join();
        } catch (InterruptedException e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
        }
    }

    private class WatchedDirectory {
        private final BiConsumer<Path, WatchEvent.Kind<Path>> listener;

        @Getter
        private final Path baseDir;

        private WatchedDirectory(Path dir, BiConsumer<Path, WatchEvent.Kind<Path>> listener) {
            this.baseDir = dir;
            this.listener = listener;
            createRecursiveWatchers(dir);
            TrackEvent.withTrace("Added watched directory").tag("location", dir).handle();
        }

        private void createRecursiveWatchers(Path dir) {
            if (!Files.isDirectory(dir)) {
                return;
            }

            try {
                dir.register(AppFileWatcher.this.watchService, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE);
                try (var stream = Files.list(dir)) {
                    // Don't follow links to not walk foreign trees or run into link cycles
                    stream.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS))
                            .forEach(this::createRecursiveWatchers);
                }
            } catch (IOException e) {
                // Can fail when the inotify watch limit is reached
                ErrorEventFactory.fromThrowable(e).omit().expected().handle();
            }
        }

        public void update(Path dir, List<WatchEvent<?>> events) {
            if (!dir.startsWith(getBaseDir())) {
                return;
            }

            for (WatchEvent<?> event : events) {
                handleWatchEvent(dir, event);
            }
        }

        private void handleWatchEvent(Path path, WatchEvent<?> event) {
            @SuppressWarnings("unchecked")
            WatchEvent<Path> ev = (WatchEvent<Path>) event;

            // Context may be null for whatever reason
            if (ev.context() == null) {
                return;
            }
            Path file = path.resolve(ev.context());

            // Check for outdated info
            if (ev.kind() == StandardWatchEventKinds.ENTRY_CREATE
                    || ev.kind() == StandardWatchEventKinds.ENTRY_MODIFY) {
                var ex = Files.exists(file);
                if (!ex) {
                    return;
                }
            }

            // Add new watcher for directory
            if (ev.kind().equals(ENTRY_CREATE) && Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                createRecursiveWatchers(file);
            }

            // Handle event
            TrackEvent.withTrace("Watch event")
                    .tag("baseDir", baseDir)
                    .tag("file", baseDir.relativize(file))
                    .tag("kind", event.kind().name())
                    .handle();
            listener.accept(file, ev.kind());
        }
    }
}
