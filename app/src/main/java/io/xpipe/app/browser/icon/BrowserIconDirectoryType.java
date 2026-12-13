package io.xpipe.app.browser.icon;

import io.xpipe.app.fs.FileEntry;
import io.xpipe.app.fs.FileKind;

import java.util.ArrayList;
import java.util.List;

public class BrowserIconDirectoryType {

    private static final BrowserIconDirectoryType ROOT = new BrowserIconDirectoryType(
            new BrowserIconVariant("browser/default_root_folder.svg", "browser/default_root_folder.svg"), null);

    private static final List<BrowserIconDirectoryType> ALL = new ArrayList<>();

    private final BrowserIconVariant icon;
    private final BrowserIconMatcher matcher;

    private BrowserIconDirectoryType(BrowserIconVariant icon, BrowserIconMatcher matcher) {
        this.icon = icon;
        this.matcher = matcher;
    }

    public static synchronized void loadDefinitions() {
        for (var d : BrowserIconDefinition.load("folder_list.txt")) {
            ALL.add(new BrowserIconDirectoryType(d.getIcon(), BrowserIconMatcher.ofNames(d.getTokens())));
        }
    }

    public static synchronized void reset() {
        ALL.clear();
    }

    public static synchronized BrowserIconDirectoryType forEntry(FileEntry entry) {
        if (entry.getKind() != FileKind.DIRECTORY) {
            return null;
        }

        var path = entry.getPath().toString();
        if (path.equals("/") || path.matches("\\w:\\\\")) {
            return ROOT;
        }

        return BrowserIconMatcher.findBest(ALL, t -> t.matcher, entry.getPath());
    }

    public String getIcon() {
        return icon.getIcon();
    }
}
