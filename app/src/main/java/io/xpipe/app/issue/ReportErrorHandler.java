package io.xpipe.app.issue;

import io.xpipe.app.core.AppCertStore;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.AppLogs;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.util.*;

import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.PatternSyntaxException;

public class ReportErrorHandler implements ErrorHandler {

    private static final ErrorHandler INSTANCE = new SyncErrorHandler(new ReportErrorHandler());
    // ErrorEvent does not override equals, so this is an identity set
    private static final Set<ErrorEvent> SENT =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public static ErrorHandler getInstance() {
        return INSTANCE;
    }

    // Events whose report is currently being sent in the background
    private static final Set<ErrorEvent> PENDING =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public static boolean wasSent(ErrorEvent ee) {
        // Pending reports count as sent, so that e.g. ignoring the error afterwards doesn't send it a second time
        return SENT.contains(ee) || PENDING.contains(ee);
    }

    // Why sending the report of an event failed, to show it to the user
    private static final Map<ErrorEvent, Throwable> FAILURES = Collections.synchronizedMap(new WeakHashMap<>());

    // Same exception, e.g. thrown in a listener once per entry, would otherwise be reported many times
    private static final Map<String, Instant> RECENT_SENDS = new ConcurrentHashMap<>();

    public static boolean claimDebouncedSend(ErrorEvent ee) {
        if (ee.getThrowable() == null) {
            return true;
        }

        // Messages are excluded as they often contain varying details for the same issue
        var signature = new StringBuilder();
        for (var t : ee.getThrowableChain()) {
            signature.append(t.getClass().getName()).append('\n');
            for (var element : t.getStackTrace()) {
                signature.append(element).append('\n');
            }
        }

        var now = Instant.now();
        var claimed = new AtomicBoolean();
        RECENT_SENDS.compute(signature.toString(), (k, last) -> {
            if (last != null && Duration.between(last, now).compareTo(Duration.ofMinutes(30)) < 0) {
                return last;
            }

            claimed.set(true);
            return now;
        });
        return claimed.get();
    }

    public static void sendAsync(ErrorEvent ee, Consumer<Throwable> onDone) {
        PENDING.add(ee);

        // Uploading attachments can take a while, so show that a report is still being sent.
        // There is nothing to do on click, so the entry stays until sending is done.
        var layout = AppLayoutModel.get();
        var queueEntry = new AppLayoutModel.QueueEntry(
                AppI18n.observable("reportSendInProgress"), new LabelGraphic.IconGraphic("mdi2u-upload"), () -> false);
        if (layout != null) {
            layout.showQueueEntry(queueEntry);
        }

        ThreadHelper.runAsync(() -> {
            Throwable unexpected = null;
            try {
                getInstance().handle(ee);
            } catch (Throwable t) {
                unexpected = t;
            } finally {
                PENDING.remove(ee);
                if (layout != null) {
                    layout.hideQueueEntry(queueEntry);
                }
            }

            // Always report the outcome, also if handling failed unexpectedly
            if (SENT.contains(ee)) {
                onDone.accept(null);
            } else {
                var failure = unexpected != null ? unexpected : FAILURES.get(ee);
                onDone.accept(failure != null ? failure : new IOException("Unknown error"));
            }
        });
    }

    private static boolean hasUserReport(ErrorEvent ee) {
        var email = ee.getEmail();
        var hasEmail = email != null && !email.isBlank();
        var text = ee.getUserReport();
        var hasText = text != null && !text.isBlank();
        return hasEmail || hasText;
    }

    // Total size of attachment contents per report, before base64 encoding.
    // Keeps the request well below what the report service and the mail to the team can handle.
    private static final long MAX_ATTACHMENTS_SIZE = 15 * 1024 * 1024;

    private static boolean doesExceedCommentSize(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }

        return text.length() > 5000;
    }

    private static Throwable adjustCopy(Throwable throwable, boolean clear) {
        if (throwable == null) {
            return null;
        }

        if (!clear) {
            return throwable;
        }

        if (throwable instanceof LicenseRequiredException) {
            return throwable;
        }

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ObjectOutputStream oos = new ObjectOutputStream(baos);
            oos.writeObject(throwable);

            ByteArrayInputStream bais = new ByteArrayInputStream(baos.toByteArray());
            ObjectInputStream ois = new ObjectInputStream(bais);
            var copy = (Throwable) ois.readObject();

            if (!(copy instanceof NullPointerException)
                    && !(copy instanceof IndexOutOfBoundsException)
                    && !(copy instanceof ClassCastException)) {
                var msgField = Throwable.class.getDeclaredField("detailMessage");
                msgField.setAccessible(true);
                msgField.set(copy, null);
            }

            if (copy instanceof FileSystemException) {
                var fileField = FileSystemException.class.getDeclaredField("file");
                fileField.setAccessible(true);
                fileField.set(copy, null);

                var otherField = FileSystemException.class.getDeclaredField("other");
                otherField.setAccessible(true);
                otherField.set(copy, null);
            }

            if (copy instanceof InvalidPathException) {
                var inputField = InvalidPathException.class.getDeclaredField("input");
                inputField.setAccessible(true);
                inputField.set(copy, "");
            }

            if (copy instanceof URISyntaxException) {
                var inputField = URISyntaxException.class.getDeclaredField("input");
                inputField.setAccessible(true);
                inputField.set(copy, "");
            }

            if (copy instanceof PatternSyntaxException) {
                var descField = PatternSyntaxException.class.getDeclaredField("desc");
                descField.setAccessible(true);
                descField.set(copy, "");

                var patternField = PatternSyntaxException.class.getDeclaredField("pattern");
                patternField.setAccessible(true);
                patternField.set(copy, "");
            }

            if (copy instanceof ProcessOutputException) {
                var prefixField = ProcessOutputException.class.getDeclaredField("prefix");
                prefixField.setAccessible(true);
                prefixField.set(copy, null);

                var suffixField = ProcessOutputException.class.getDeclaredField("suffix");
                suffixField.setAccessible(true);
                suffixField.set(copy, null);

                var outputField = ProcessOutputException.class.getDeclaredField("output");
                outputField.setAccessible(true);
                outputField.set(copy, "");
            }

            var causeField = Throwable.class.getDeclaredField("cause");
            causeField.setAccessible(true);
            causeField.set(copy, adjustCopy(throwable.getCause(), true));

            var suppressedField = Throwable.class.getDeclaredField("suppressedExceptions");
            suppressedField.setAccessible(true);
            var suppressed = throwable.getSuppressed();
            if (suppressed.length > 0) {
                suppressedField.set(
                        copy,
                        Arrays.stream(suppressed).map(s -> adjustCopy(s, true)).toList());
            }

            return copy;
        } catch (Throwable e) {
            // This can fail for example when the underlying exception is not serializable
            // and comes from some third party library, or we don't have reflective access
            if (AppLogs.get() != null) {
                AppLogs.get().logException("Unable to adjust exception", e);
            }
            return throwable;
        }
    }

    private static boolean captureEvent(ErrorEvent ee) {
        if (!hasUserReport(ee) && "User Report".equals(ee.getDescription())) {
            FAILURES.put(ee, new IllegalStateException(AppI18n.get("reportEmpty")));
            return false;
        }

        var data = ErrorReportData.of(ee, ee.getThrowable() != null ? adjustCopy(ee.getThrowable(), !ee.isShouldSendDiagnostics()) : null);
        try {
            send(data);
            FAILURES.remove(ee);
            return true;
        } catch (Throwable t) {
            FAILURES.put(ee, t);
            AppLogs.get().logException("Unable to send error report", t);
            return false;
        }
    }

    private static void send(ErrorReportData data) throws Exception {
        if (data.isDiagnostics()) {
            // Write all buffered output to log files to ensure that we get all information
            if (AppLogs.get() != null) {
                AppLogs.get().flush();
            }

            var atts = data.getAttachments().stream()
                    .map(d -> {
                        try {
                            var toUse = d;
                            if (Files.isDirectory(d)) {
                                toUse = AttachmentHelper.compressZipfile(
                                        d,
                                        AppSystemInfo.ofCurrent()
                                                .getTemp()
                                                .resolve(d.getFileName().toString() + ".zip"));
                            }
                            return toUse;
                        } catch (Exception ex) {
                            ex.printStackTrace();
                            return (Path) null;
                        }
                    })
                    .filter(attachment -> attachment != null)
                    .toList();
            data = data.withAttachments(atts);
        } else {
            // Attachment contents are uploaded, so they are only included if the user agreed to send diagnostics
            data = data.withAttachments(List.of());
        }

        if (doesExceedCommentSize(data.getUserFeedback())) {
            try {
                var report = Files.createTempFile("report", ".txt");
                Files.writeString(report, data.getUserFeedback());
                var atts = new ArrayList<>(data.getAttachments());
                atts.add(report);
                data = data.withUserFeedback("<Attachment>").withAttachments(atts);
            } catch (Exception ex) {
                AppLogs.get().logException("Unable to create report file", ex);
            }
        }

        var httpProxy = HttpProxy.getActiveProxy();
        var doProxy = httpProxy.isPresent() && !HttpProxy.disableTlsVerification() && AppCertStore.get().getCertificates().isEmpty();
        try (var client = HttpHelper.client(doProxy ? httpProxy.orElse(null) : null, !HttpProxy.disableTlsVerification())) {
            var json = toJson(data);
            var req = HttpRequest.newBuilder()
                    .uri(URI.create("https://report.xpipe.io/submit"))
                    // Generous for slow uploads of attachments, but a stalled connection must not hang forever
                    .timeout(Duration.ofMinutes(3))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            var response = client.send(req, HttpResponse.BodyHandlers.ofString());
            checkResponse(response);
        }
    }

    private static void checkResponse(HttpResponse<String> response) throws IOException {
        // Proxy authentication errors are handled there, including an action to open the proxy settings
        if (response.statusCode() == 407) {
            HttpHelper.checkOrThrow(response);
        }

        if (response.statusCode() >= 400) {
            var reason = errorReason(response);
            throw new IOException(
                    "Report service returned HTTP " + response.statusCode() + (reason != null ? ": " + reason : ""));
        }
    }

    private static final int MAX_PLAIN_REASON_LENGTH = 300;

    private static String errorReason(HttpResponse<String> response) {
        var body = response.body();
        if (body == null || body.isBlank()) {
            return null;
        }

        try {
            var error = JacksonMapper.getDefault().readTree(body).get("error");
            if (error != null && error.isString()) {
                return error.asString();
            }
        } catch (Exception ignored) {
            // Not a JSON body
        }

        // Short plain text messages, e.g. from a proxy in between, are still useful
        var contentType = response.headers().firstValue("Content-Type").orElse("");
        if (contentType.startsWith("text/plain") && body.length() <= MAX_PLAIN_REASON_LENGTH) {
            return body.strip();
        }

        return null;
    }

    private static String toJson(ErrorReportData data) {
        var mapper = JacksonMapper.getDefault();
        var tree = (ObjectNode) mapper.valueToTree(data);
        var attachments = tree.putArray("attachments");
        var omitted = tree.putArray("omittedAttachments");
        long total = 0;
        for (var attachment : data.getAttachments()) {
            var name = attachment.getFileName() != null ? attachment.getFileName().toString() : attachment.toString();
            try {
                if (!Files.isRegularFile(attachment)) {
                    continue;
                }

                var size = Files.size(attachment);
                if (total + size > MAX_ATTACHMENTS_SIZE) {
                    omitted.add(name);
                    continue;
                }

                var entry = attachments.addObject();
                entry.put("name", name);
                entry.put("data", Base64.getEncoder().encodeToString(Files.readAllBytes(attachment)));
                total += size;
            } catch (Exception ex) {
                omitted.add(name);
                AppLogs.get().logException("Unable to read report attachment " + attachment, ex);
            }
        }
        return mapper.writeValueAsString(tree);
    }

    public void handle(ErrorEvent ee) {
        // Assume that this object is wrapped by a synchronous error handler
        if (captureEvent(ee)) {
            SENT.add(ee);
        }
    }
}
