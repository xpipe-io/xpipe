package io.xpipe.app.util;

import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;

import lombok.Value;

import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.Predicate;

public class GithubReleaseDownloader {

    public static Path getDownloadTempFile(String repository, String id, Predicate<String> filter) throws Exception {
        var tempDir = AppLocalTemp.getLocalTempDataDirectory("github");
        var temp = tempDir.resolve(id);
        var cached = Files.exists(temp);
        if (cached) {
            var age = Duration.between(Files.getLastModifiedTime(temp).toInstant(), Instant.now());
            if (age.toDays() < 1) {
                return temp;
            }
        }

        HttpResponse<byte[]> r;
        try {
            var asset = getAsset(repository, "latest", filter);
            var request = HttpRequest.newBuilder()
                    .GET()
                    .uri(URI.create(asset.getUrl()))
                    .build();
            r = HttpHelper.client().send(request, HttpResponse.BodyHandlers.ofByteArray());
            HttpHelper.checkOrThrow(r);
            checkDigest(asset, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(r.body())));
        } catch (Exception ex) {
            if (!cached) {
                throw ex;
            }

            // An outdated download is still better than none, e.g. when offline or rate limited
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
            return temp;
        }

        Files.createDirectories(tempDir);
        // Write to a separate file first so that an interrupted download never leaves a partial archive behind
        var partial = AppLocalTemp.createTempFile(tempDir, id, ".part");
        try {
            Files.write(partial, r.body());
            Files.move(partial, temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(partial);
        }
        return temp;
    }

    public static void extractTarEntry(Path tarFile, String path, Path target) throws Exception {
        var c = CommandBuilder.of().add("tar");
        c.add("-C").addFile(target.getParent());
        var gz = tarFile.getFileName().toString().endsWith(".gz");
        // -m sets the extracted file's modification time to now instead of the archive's, the cache relies on it
        c.add("-x", "-m").addIf(gz, "-z").add("-f");
        c.addFile(tarFile);
        c.addFile(path);

        Files.createDirectories(target.getParent());
        LocalShell.getShell().command(c).execute();
    }

    @Value
    private static class Asset {
        String name;
        String url;
        String digest;
    }

    public static void checkReleaseAssetDigest(String repository, String tag, String assetName, Path file)
            throws Exception {
        Asset asset;
        try {
            asset = getAsset(repository, "tags/" + tag, assetName::equals);
        } catch (Exception ex) {
            // The API is rate limited, which should not prevent the download
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
            return;
        }

        var digest = MessageDigest.getInstance("SHA-256");
        try (var in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        checkDigest(asset, HexFormat.of().formatHex(digest.digest()));
    }

    // The latest release excludes pre-releases and drafts, unlike the first entry of the release list
    private static Asset getAsset(String repository, String release, Predicate<String> filter) throws Exception {
        var request = HttpRequest.newBuilder()
                .GET()
                .uri(URI.create("https://api.github.com/repos/" + repository + "/releases/" + release))
                .build();
        var r = HttpHelper.client().send(request, HttpResponse.BodyHandlers.ofString());
        HttpHelper.checkOrThrow(r);

        var latest = JacksonMapper.getDefault().readTree(r.body());
        var assets = latest.required("assets");
        for (var asset : assets) {
            var name = asset.required("name").asString();
            if (filter.test(name)) {
                var url = asset.required("browser_download_url").asString();
                var digest = asset.get("digest");
                return new Asset(name, url, digest != null && digest.isString() ? digest.asString() : null);
            }
        }

        throw new IllegalStateException("Unable to find download url for " + repository);
    }

    // GitHub provides digests in the format sha256:<hex> for release assets
    private static void checkDigest(Asset asset, String actual) {
        if (asset.getDigest() == null || !asset.getDigest().startsWith("sha256:")) {
            return;
        }

        var expected = asset.getDigest().substring("sha256:".length()).toLowerCase(Locale.ROOT);
        if (!expected.equals(actual)) {
            throw new IllegalStateException(
                    "Checksum mismatch for downloaded file " + asset.getName() + ": expected " + expected + ", got " + actual);
        }
    }
}
