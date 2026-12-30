package io.xpipe.app.comp.base;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.AppResources;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.MarkdownHelper;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.Hyperlinks;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableValue;
import javafx.concurrent.Worker;
import javafx.collections.ListChangeListener;
import javafx.scene.Node;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TextArea;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;

import lombok.SneakyThrows;
import org.apache.commons.io.FileUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

public class MarkdownComp extends RegionBuilder<StackPane> {

    private static Boolean WEB_VIEW_SUPPORTED;
    private static Path DIR;
    private final ObservableValue<String> markdown;
    private final UnaryOperator<String> htmlTransformation;
    private final boolean bodyPadding;

    public MarkdownComp(String markdown, UnaryOperator<String> htmlTransformation, boolean bodyPadding) {
        this.markdown = new ReadOnlyStringWrapper(markdown);
        this.htmlTransformation = htmlTransformation;
        this.bodyPadding = bodyPadding;
    }

    public MarkdownComp(
            ObservableValue<String> markdown, UnaryOperator<String> htmlTransformation, boolean bodyPadding) {
        this.markdown = markdown;
        this.htmlTransformation = htmlTransformation;
        this.bodyPadding = bodyPadding;
    }

    private Path getHtmlFile(String markdown) {
        if (DIR == null) {
            DIR = AppCache.getBasePath().resolve("md");
        }

        if (markdown == null) {
            return null;
        }

        // Key the file by the final html so that the padding and transformation are taken into account
        var html = MarkdownHelper.toHtml(markdown, s -> s, htmlTransformation, bodyPadding ? "padded" : null);
        // Rebuild files for updates in case the css have been changed
        var hash = AppProperties.get().isImage()
                ? sha256(html + AppProperties.get().getVersion())
                : sha256(html);
        var file = DIR.resolve("md-" + hash + ".html");
        if (Files.exists(file)) {
            return file;
        }

        try {
            // Workaround for https://bugs.openjdk.org/browse/JDK-8199014
            FileUtils.forceMkdir(file.getParent().toFile());
            Files.writeString(file, html);
            return file;
        } catch (IOException e) {
            // Any possible IO errors can occur here
            ErrorEventFactory.fromThrowable(e).expected().handle();
            return null;
        }
    }

    @SneakyThrows
    private static String sha256(String s) {
        var digest = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    @SneakyThrows
    private WebView createWebView(BooleanProperty loading) {
        var wv = new WebView();
        wv.setMinWidth(100);
        wv.setMinHeight(100);
        wv.getEngine().setJavaScriptEnabled(false);
        wv.setContextMenuEnabled(false);
        wv.setPageFill(Color.TRANSPARENT);
        wv.getEngine()
                .setUserDataDirectory(AppCache.getBasePath().resolve("webview").toFile());

        if (AppPrefs.get() != null) {
            Listeners.subscribeWeak(wv, AppPrefs.get().theme(), (webView, v) -> {
                if (v != null) {
                    var theme = v.isDark() ? "misc/github-markdown-dark.css" : "misc/github-markdown-light.css";
                    var url = AppResources.getIntegratedResourceURL(AppResources.MAIN_MODULE, theme)
                            .orElseThrow();
                    webView.getEngine().setUserStyleSheetLocation(url.toString());
                }
            });
        }

        // The content is loaded asynchronously, so hide the web view until then
        // Otherwise, the empty initial page is briefly shown as a white rectangle
        wv.setVisible(false);
        wv.getEngine().getLoadWorker().stateProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue == Worker.State.SUCCEEDED || newValue == Worker.State.FAILED) {
                wv.setVisible(true);
                loading.set(false);
            }
        });

        var counter = new AtomicInteger();
        markdown.subscribe(val -> {
            // Rendering the markdown and writing the file can take a while, so do it in the background
            var current = counter.incrementAndGet();
            ThreadHelper.runAsync(() -> {
                var file = getHtmlFile(val);
                if (file == null) {
                    PlatformThread.runLaterIfNeeded(() -> loading.set(false));
                    return;
                }

                PlatformThread.runLaterIfNeeded(() -> {
                    // Ignore outdated results if the markdown changed in the meantime
                    if (current != counter.get()) {
                        return;
                    }

                    wv.getEngine().load(file.toUri().toString());
                });
            });
        });

        // WebKit derives the scrollbar thickness from the pref width of a test scrollbar child
        // The scrollbars overlay the content, so keep it within the 8px right padding of the markdown css
        wv.getChildrenUnmodifiable().forEach(MarkdownComp::resizeScrollBar);
        wv.getChildrenUnmodifiable().addListener((ListChangeListener<Node>) c -> {
            while (c.next()) {
                c.getAddedSubList().forEach(MarkdownComp::resizeScrollBar);
            }
        });

        wv.getStyleClass().add("markdown-comp");
        addLinkHandler(wv.getEngine());
        return wv;
    }

    private static void resizeScrollBar(Node node) {
        if (node instanceof ScrollBar sb) {
            sb.setMinWidth(0);
            sb.setPrefWidth(7);
            sb.setMaxWidth(7);
        }
    }

    private void addLinkHandler(WebEngine engine) {
        engine.getLoadWorker()
                .stateProperty()
                .addListener((observable, oldValue, newValue) -> Platform.runLater(() -> {
                    String toOpen = engine.getLoadWorker().getMessage().strip().replace("Loading ", "");
                    try {
                        var uri = URI.create(toOpen);
                        if (uri.getScheme() != null && Set.of("http", "https", "mailto").contains(uri.getScheme().toLowerCase(Locale.ROOT))) {
                            engine.getLoadWorker().cancel();
                            Hyperlinks.open(toOpen);
                        }
                    } catch (IllegalArgumentException ignored) {}
                }));
    }

    @Override
    public StackPane createSimple() {
        var sp = new StackPane();

        // Creating a web view is slow, so wait until it is actually shown, e.g. not when prebuilt in the background
        // Do it before the css and layout pass to not delay it by a frame
        var listener = new Runnable() {
            @Override
            public void run() {
                if (!sp.getChildren().isEmpty() || !isTreeVisible(sp)) {
                    return;
                }

                populate(sp);
                // The listeners are currently being iterated
                var scene = sp.getScene();
                Platform.runLater(() -> scene.removePreLayoutPulseListener(this));
            }
        };
        sp.sceneProperty().subscribe((o, n) -> {
            if (o != null) {
                o.removePreLayoutPulseListener(listener);
            }
            if (n != null && sp.getChildren().isEmpty()) {
                n.addPreLayoutPulseListener(listener);
            }
        });
        return sp;
    }

    private static boolean isTreeVisible(Node node) {
        for (var n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private void populate(StackPane sp) {
        if (OsType.ofLocal() == OsType.WINDOWS && AppProperties.get().getArch().equals("arm64")) {
            WEB_VIEW_SUPPORTED = false;
        }

        if (WEB_VIEW_SUPPORTED == null || WEB_VIEW_SUPPORTED) {
            try {
                var loading = new SimpleBooleanProperty(true);
                var wv = createWebView(loading);
                WEB_VIEW_SUPPORTED = true;
                var icon = new LoadingIconComp(loading, AppFontSizes::title).build();
                icon.setMouseTransparent(true);
                icon.setPrefSize(50, 50);
                sp.getChildren().addAll(wv, icon);
            } catch (Throwable t) {
                var event = ErrorEventFactory.fromThrowable(t);
                // The native web view library can't be loaded on some systems
                if (t instanceof LinkageError) {
                    event.expected();
                }
                event.handle();
                WEB_VIEW_SUPPORTED = false;
            }
        }

        if (!WEB_VIEW_SUPPORTED) {
            var text = new TextArea();
            text.setEditable(false);
            text.setWrapText(true);
            markdown.subscribe(s -> {
                PlatformThread.runLaterIfNeeded(() -> {
                    text.setText(s);
                });
            });
            sp.getChildren().add(text);
        }
    }
}
