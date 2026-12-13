package io.xpipe.app.browser.icon;

import io.xpipe.app.fs.FileEntry;
import io.xpipe.app.fs.FileKind;

import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

public class BrowserIconFileType {

    private static final List<BrowserIconFileType> ALL = new ArrayList<>();

    @Getter
    private final String id;

    private final BrowserIconVariant icon;
    private final BrowserIconMatcher matcher;

    private BrowserIconFileType(String id, BrowserIconVariant icon, BrowserIconMatcher matcher) {
        this.id = id;
        this.icon = icon;
        this.matcher = matcher;
    }

    public static synchronized BrowserIconFileType byId(String id) {
        return ALL.stream()
                .filter(fileType -> fileType.getId().equals(id))
                .findAny()
                .orElseThrow();
    }

    public static synchronized void loadDefinitions() {
        for (var d : BrowserIconDefinition.load("file_list.txt")) {
            ALL.add(new BrowserIconFileType(d.getId(), d.getIcon(), BrowserIconMatcher.ofFileTokens(d.getTokens())));
        }
    }

    public static synchronized void reset() {
        ALL.clear();
    }

    public static synchronized List<BrowserIconFileType> getAll() {
        return ALL;
    }

    public static synchronized BrowserIconFileType forEntry(FileEntry entry) {
        if (entry.getKind() == FileKind.DIRECTORY) {
            return null;
        }

        return BrowserIconMatcher.findBest(ALL, t -> t.matcher, entry.getPath());
    }

    public boolean matches(FileEntry entry) {
        return entry.getKind() != FileKind.DIRECTORY && matcher.matches(entry.getPath());
    }

    public String getIcon() {
        return icon.getIcon();
    }
}
