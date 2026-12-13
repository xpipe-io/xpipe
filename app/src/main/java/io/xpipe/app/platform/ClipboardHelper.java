package io.xpipe.app.platform;

import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.SecretValue;

import javafx.animation.PauseTransition;
import javafx.scene.input.Clipboard;
import javafx.scene.input.DataFormat;
import javafx.util.Duration;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

public class ClipboardHelper {

    private static final AppLayoutModel.QueueEntry PASSWORD_COPY_QUEUE_ENTRY = new AppLayoutModel.QueueEntry(
            AppI18n.observable("passwordCopied"),
            new LabelGraphic.IconGraphic("mdi2c-clipboard-check-outline"),
            () -> true);

    private static final AppLayoutModel.QueueEntry TEXT_COPY_QUEUE_ENTRY = new AppLayoutModel.QueueEntry(
            AppI18n.observable("copiedToClipboard"),
            new LabelGraphic.IconGraphic("mdi2c-clipboard-check-outline"),
            () -> true);

    private static void apply(Map<DataFormat, Object> map, AppLayoutModel.QueueEntry notification) {
        Clipboard clipboard = Clipboard.getSystemClipboard();
        var hasText = map.containsKey(DataFormat.PLAIN_TEXT);
        var hasUrl = map.containsKey(DataFormat.URL);
        Map<DataFormat, Object> contents = Stream.of(
                        // When we copy textual content, erase other types to
                        // not keep different variants of text in the clipboard
                        hasText || hasUrl ? null : DataFormat.RTF,
                        hasText || hasUrl ? null : DataFormat.HTML,
                        hasText || hasUrl ? null : DataFormat.IMAGE,
                        hasText || hasUrl ? null : DataFormat.FILES,
                        // Do the same for text and URLs
                        hasUrl && !hasText ? null : DataFormat.PLAIN_TEXT,
                        hasText && !hasUrl ? null : DataFormat.URL
                        )
                .filter(dataFormat -> dataFormat != null)
                .map(dataFormat -> {
                    try {
                        // This can fail if the clipboard data is invalid
                        return new AbstractMap.SimpleEntry<>(dataFormat, clipboard.getContent(dataFormat));
                    } catch (Exception e) {
                        return new AbstractMap.SimpleEntry<>(dataFormat, null);
                    }
                })
                .collect(HashMap::new, (m, v) -> m.put(v.getKey(), v.getValue()), HashMap::putAll);
        contents.putAll(map);
        contents.entrySet().removeIf(e -> e.getValue() == null);
        clipboard.setContent(contents);

        if (notification != null) {
            AppLayoutModel.get().showQueueEntry(notification, java.time.Duration.ofSeconds(15), true);
        }
    }

    // Clipboard history, cloud clipboard sync, and clipboard managers skip content that has these formats
    // https://learn.microsoft.com/en-us/windows/win32/dataxchg/clipboard-formats
    // JavaFX can't create the macOS org.nspasteboard.ConcealedType as it converts custom formats to dynamic UTIs
    private static Map<DataFormat, Object> getConcealedFormats() {
        if (OsType.ofLocal() == OsType.WINDOWS) {
            return Map.of(
                    getDataFormat("ExcludeClipboardContentFromMonitorProcessing"), ByteBuffer.wrap(new byte[] {1}));
        }

        if (OsType.ofLocal() == OsType.LINUX) {
            return Map.of(
                    getDataFormat("x-kde-passwordManagerHint"),
                    ByteBuffer.wrap("secret".getBytes(StandardCharsets.UTF_8)));
        }

        return Map.of();
    }

    private static DataFormat getDataFormat(String id) {
        // The constructor throws if the format already exists
        var existing = DataFormat.lookupMimeType(id);
        return existing != null ? existing : new DataFormat(id);
    }

    public static void copyPassword(SecretValue pass, boolean userInitiated) {
        if (pass == null) {
            return;
        }

        PlatformThread.runLaterIfNeededBlocking(() -> {
            Clipboard clipboard = Clipboard.getSystemClipboard();
            var text = clipboard.getString();

            var content = new HashMap<>(getConcealedFormats());
            content.put(DataFormat.PLAIN_TEXT, pass.getSecretValue());
            apply(content, PASSWORD_COPY_QUEUE_ENTRY);

            if (!userInitiated) {
                var shown = AppCache.getBoolean("clipboardDialogShown", false);
                if (!shown) {
                    AppDialog.information("clipboardNotice");
                    AppCache.update("clipboardDialogShown", true);
                }
            }

            var transition = new PauseTransition(Duration.millis(25000));
            transition.setOnFinished(e -> {
                var present = clipboard.getString();
                if (present != null && present.equals(pass.getSecretValue())) {
                    var map = new HashMap<DataFormat, Object>();
                    map.put(DataFormat.PLAIN_TEXT, text);
                    apply(map, null);
                }
            });
            transition.play();
        });
    }

    public static void copyText(String s) {
        PlatformThread.runLaterIfNeededBlocking(() -> {
            apply(Map.of(DataFormat.PLAIN_TEXT, s), TEXT_COPY_QUEUE_ENTRY);
        });
    }

    public static void copyUrl(String s) {
        PlatformThread.runLaterIfNeededBlocking(() -> {
            apply(Map.of(DataFormat.URL, s, DataFormat.PLAIN_TEXT, s), TEXT_COPY_QUEUE_ENTRY);
        });
    }
}
