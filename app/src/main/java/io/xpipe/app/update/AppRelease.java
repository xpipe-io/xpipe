package io.xpipe.app.update;

import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.util.OsType;

import lombok.Value;

@Value
public class AppRelease {

    String repository;
    String tag;
    String url;
    String browserUrl;
    String file;

    public static AppRelease ofInstaller(String tag) {
        var type = AppInstaller.getSuitablePlatformAsset();
        var os =
                switch (OsType.ofLocal()) {
                    case OsType.Linux ignored -> "linux";
                    case OsType.MacOs ignored -> "macos";
                    case OsType.Windows ignored -> "windows";
                };
        var arch = AppProperties.get().getArch();
        var name = "xpipe-installer-%s-%s.%s".formatted(os, arch, type.getExtension());
        var repository = "xpipe-io/" + AppNames.ofCurrent().getKebapName();
        var url = "https://github.com/%s/releases/download/%s/%s".formatted(repository, tag, name);
        var browser = "https://github.com/%s/releases/%s".formatted(repository, tag);
        return new AppRelease(repository, tag, url, browser, name);
    }

    public static AppRelease ofPortable(String tag) {
        var ext =
                switch (OsType.ofLocal()) {
                    case OsType.Linux ignored -> "tar.gz";
                    case OsType.MacOs ignored -> "dmg";
                    case OsType.Windows ignored -> "zip";
                };
        var os =
                switch (OsType.ofLocal()) {
                    case OsType.Linux ignored -> "linux";
                    case OsType.MacOs ignored -> "macos";
                    case OsType.Windows ignored -> "windows";
                };
        var arch = AppProperties.get().getArch();
        var name = "xpipe-portable-%s-%s.%s".formatted(os, arch, ext);
        var repository = "xpipe-io/" + AppNames.ofCurrent().getKebapName();
        var url = "https://github.com/%s/releases/download/%s/%s".formatted(repository, tag, name);
        var browser = "https://github.com/%s/releases/%s".formatted(repository, tag);
        return new AppRelease(repository, tag, url, browser, name);
    }
}
