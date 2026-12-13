package io.xpipe.app.core;

import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.util.ThreadHelper;

import com.sun.management.HotSpotDiagnosticMXBean;
import lombok.SneakyThrows;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.management.ObjectName;

public class AppHeapAnalysis {

    private static final int ROUNDS = 10;

    public static void run() throws Throwable {
        // Warm up caches and lazy initialization so that only per-round growth remains
        round();

        var histograms = new ArrayList<Map<String, Long>>();
        histograms.add(histogram());
        for (int i = 0; i < ROUNDS; i++) {
            round();
            histograms.add(histogram());
        }

        var before = histograms.getFirst();
        var after = histograms.getLast();
        // Only report classes that grow steadily, retained state of the last round or GC noise do not
        var leaks = after.entrySet().stream()
                .filter(e -> isRelevant(e.getKey()))
                .filter(e -> e.getValue() - before.getOrDefault(e.getKey(), 0L) >= ROUNDS)
                .filter(e -> growsContinually(histograms, e.getKey()))
                // A one-time increase in the first rounds is lazy initialization, a leak still grows later on
                .filter(e -> e.getValue() > histograms.get(ROUNDS / 2).getOrDefault(e.getKey(), 0L))
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .toList();
        for (var leak : leaks) {
            TrackEvent.withWarn("Possible leak")
                    .tag("class", leak.getKey())
                    .tag("before", before.getOrDefault(leak.getKey(), 0L))
                    .tag("after", leak.getValue())
                    .tag(
                            "rounds",
                            histograms.stream()
                                    .map(h -> String.valueOf(h.getOrDefault(leak.getKey(), 0L)))
                                    .collect(Collectors.joining(" ")))
                    .handle();
        }

        if (!leaks.isEmpty()) {
            dumpHeap("heap.hprof");
        } else {
            TrackEvent.withInfo("No leaks detected").handle();
        }

        AppOperationMode.switchToSyncOrThrow(AppOperationMode.GUI);
    }

    public static void runAfterShutdown() throws Exception {
        var remaining = histogram().entrySet().stream()
                .filter(e -> isRelevant(e.getKey()))
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .limit(50)
                .toList();
        for (var entry : remaining) {
            TrackEvent.withInfo("Remaining after shutdown")
                    .tag("class", entry.getKey())
                    .tag("instances", entry.getValue())
                    .handle();
        }
        dumpHeap("heap-shutdown.hprof");
    }

    private static boolean isRelevant(String className) {
        return className.startsWith("javafx.scene.") || className.startsWith("io.xpipe.");
    }

    private static void dumpHeap(String name) throws Exception {
        var file = AppProperties.get().getDataDir().resolve(name);
        Files.deleteIfExists(file);
        ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class).dumpHeap(file.toString(), true);
        TrackEvent.withWarn("Heap dump written").tag("file", file).handle();
    }

    private static boolean growsContinually(List<Map<String, Long>> histograms, String name) {
        for (int i = 1; i < histograms.size(); i++) {
            if (histograms.get(i).getOrDefault(name, 0L) < histograms.get(i - 1).getOrDefault(name, 0L)) {
                return false;
            }
        }
        return true;
    }

    @SneakyThrows
    private static void round() {
        AppOperationMode.switchToSyncOrThrow(AppOperationMode.GUI);
        ThreadHelper.sleep(1000);

        var mw = AppMainWindow.get();
        PlatformThread.runLaterIfNeededBlocking(() -> {
            AppStyle.reloadStylesheets(mw.getStage().getScene());
        });

        var tab = BrowserFullSessionModel.DEFAULT.openFileSystemSync(
                DataStorage.get().local().ref(),
                null,
                m -> m.getFileSystem().getShell().orElseThrow().view().userHome(),
                null,
                true);
        ThreadHelper.sleep(2000);
        AppLayoutModel.get().selectSettings();
        ThreadHelper.sleep(1000);
        AppLayoutModel.get().selectLicense();
        ThreadHelper.sleep(1000);
        BrowserFullSessionModel.DEFAULT.closeSync(tab);
        AppLayoutModel.get().selectBrowser();
        ThreadHelper.sleep(2000);
        AppLayoutModel.get().selectConnections();

        DataStorage.get().getStoreCategories().forEach(dataStoreCategory -> {
            StoreViewState.get().selectCategoryIntoViewIfNeeded(StoreViewState.get().getCategoryWrapper(dataStoreCategory));
            ThreadHelper.sleep(200);
        });

        AppOperationMode.switchToSyncOrThrow(AppOperationMode.BACKGROUND);
    }

    private static Map<String, Long> histogram() throws Exception {
        for (int i = 0; i < 3; i++) {
            System.gc();
            ThreadHelper.sleep(500);
        }

        var out = (String) ManagementFactory.getPlatformMBeanServer()
                .invoke(
                        new ObjectName("com.sun.management:type=DiagnosticCommand"),
                        "gcClassHistogram",
                        new Object[] {new String[0]},
                        new String[] {String[].class.getName()});
        var map = new HashMap<String, Long>();
        for (var line : out.lines().toList()) {
            // Format: "   1:   12345   678900  java.lang.String (java.base@25)"
            var parts = line.trim().split("\\s+");
            if (parts.length >= 4 && parts[0].endsWith(":")) {
                map.merge(parts[3], Long.parseLong(parts[1]), Long::sum);
            }
        }
        return map;
    }
}
