package io.xpipe.app.update;

import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.UpdateChannel;
import io.xpipe.app.util.*;

import org.apache.commons.io.FileUtils;
import tools.jackson.databind.node.JsonNodeFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

public class AppDownloads {

    public static Path downloadArtifact(AppRelease release) throws Exception {
        var downloadFile = AppCache.getBasePath().resolve(release.getFile());
        try {
            var builder = HttpRequest.newBuilder();
            var httpRequest = builder.uri(URI.create(release.getUrl())).GET().build();
            var client = HttpHelper.client();
            // The file name is the same for every version, so an older and larger installer might still exist
            var response = client.send(
                    httpRequest,
                    HttpResponse.BodyHandlers.ofFile(
                            downloadFile,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.WRITE,
                            StandardOpenOption.TRUNCATE_EXISTING));
            HttpHelper.checkOrThrow(response);
            GithubReleaseDownloader.checkReleaseAssetDigest(
                    release.getRepository(), release.getTag(), release.getFile(), downloadFile);

            TrackEvent.withInfo("Downloaded asset")
                    .tag("version", release.getTag())
                    .tag("url", release.getUrl())
                    .tag("size", FileUtils.byteCountToDisplaySize(Files.size(downloadFile)))
                    .tag("target", downloadFile)
                    .handle();

            return downloadFile;
        } catch (Exception ex) {
            // An error response body or partial download would otherwise be left behind as the installer
            Files.deleteIfExists(downloadFile);
            if (ex instanceof IOException) {
                // All sorts of things can go wrong when downloading, this is expected
                ErrorEventFactory.expected(ex);
            }
            throw ex;
        }
    }

    public static String downloadChangelog(String version) throws Exception {
        try {
            var uri = URI.create(
                    "https://api.xpipe.io/changelog?from=" + AppProperties.get().getVersion()
                            + "&to="
                            + version
                            + "&stage="
                            + AppProperties.get().isStaging());
            var builder = HttpRequest.newBuilder();
            var httpRequest = builder.uri(uri).GET().build();
            var client = HttpHelper.client();
            var response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            HttpHelper.checkOrThrow(response);
            var json = JacksonMapper.getDefault().readTree(response.body());
            var changelog = json.required("changelog").asString();
            return changelog;
        } catch (IOException ex) {
            // All sorts of things can go wrong when downloading, this is expected
            ErrorEventFactory.expected(ex);
            throw ex;
        }
    }

    public static AppRelease queryLatestVersion(boolean first, UpdateChannel channel) throws Exception {
        try {
            var req = JsonNodeFactory.instance.objectNode();
            req.put("channel", channel.getApiValue());
            req.put("initial", AppProperties.get().isInitialLaunch() && first);
            req.put("ptb", AppProperties.get().isStaging());
            req.put("os", OsType.ofLocal().getId());
            req.put("arch", AppProperties.get().getArch());
            req.put("uuid", AppProperties.get().getUuid().toString());
            req.put("version", AppProperties.get().getVersion());
            req.put("first", first);
            req.put("license", LicenseProvider.get().getLicenseTypeId());
            req.put("dist", AppDistributionType.get().getId());
            req.put(
                    "lang",
                    AppPrefs.get() != null
                            ? AppPrefs.get().language().getValue().getId()
                            : null);
            var url = URI.create("https://api.xpipe.io/version");

            var builder = HttpRequest.newBuilder();
            var httpRequest = builder.uri(url)
                    .POST(HttpRequest.BodyPublishers.ofString(req.toPrettyString()))
                    .build();
            var client = HttpHelper.client();
            var response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            HttpHelper.checkOrThrow(response);

            var dateEntry = response.headers().firstValue("Date");
            if (dateEntry.isPresent()) {
                LicenseProvider.get().updateDate(dateEntry.get());
            }

            var json = JacksonMapper.getDefault().readTree(response.body());
            var ver = json.required("version").asString();
            var ptbAvailable = json.get("ptbAvailable");
            if (ptbAvailable != null) {
                var b = ptbAvailable.asBoolean();
                if (b && AppLayoutModel.get() != null && !AppProperties.get().isStaging()) {
                    GlobalTimer.delay(
                            () -> {
                                AppLayoutModel.get().getPtbAvailable().set(true);
                            },
                            Duration.ofSeconds(20));
                }
            }
            return AppRelease.ofInstaller(ver);
        } catch (Exception e) {
            throw ErrorEventFactory.expected(e);
        }
    }
}
