package io.xpipe.app.issue;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.PlatformState;
import io.xpipe.app.util.LicenseProvider;
import io.xpipe.app.util.LicenseRequiredException;

import org.kordamp.ikonli.javafx.FontIcon;

import java.time.Duration;
import java.util.stream.Stream;

public class GuiErrorHandler extends GuiErrorHandlerBase implements ErrorHandler {

    private final ErrorHandler log = new LogErrorHandler();

    @Override
    public void handle(ErrorEvent event) {
        log.handle(event);

        if (event.isOmitted() && PlatformState.getCurrent() != PlatformState.RUNNING) {
            ErrorAction.ignore().handle(event);
            return;
        }

        if (!startupGui(throwable -> {
            var second = ErrorEventFactory.fromThrowable(throwable).build();
            log.handle(second);
            ErrorAction.ignore().handle(second);
        })) {
            return;
        }

        if (event.isOmitted()) {
            ErrorAction.ignore().handle(event);
            if (AppLayoutModel.get() != null) {

                // If we somehow spam errors, don't create thousands of queue entries
                var full = AppLayoutModel.get().getQueueEntries().size() > 5;
                if (full) {
                    return;
                }

                AppLayoutModel.get()
                        .showQueueEntry(
                                new AppLayoutModel.QueueEntry(
                                        AppI18n.observable("errorOccurred"),
                                        new LabelGraphic.NodeGraphic(() -> {
                                            var graphic = new FontIcon("mdoal-error_outline");
                                            graphic.getStyleClass().add("graphic");
                                            graphic.getStyleClass().add("error");
                                            return graphic;
                                        }),
                                        () -> {
                                            handleGui(event);
                                            return true;
                                        }),
                                Duration.ofSeconds(10),
                                true);
            }
            return;
        }

        try {
            handleGui(event);
        } catch (Error e) {
            // For serious errors, just log them to prevent loop
            ErrorAction.ignore().handle(ErrorEventFactory.fromThrowable(e).build());
        }
    }

    private void handleGui(ErrorEvent event) {
        var lex = event.getThrowableChain().stream()
                .flatMap(throwable -> throwable instanceof LicenseRequiredException le ? Stream.of(le) : Stream.of())
                .findFirst();
        if (lex.isPresent()) {
            LicenseProvider.get().showLicenseAlert(lex.get());
            if (!LicenseProvider.get().hasPaidLicense()) {
                event.clearAttachments();
                ErrorAction.ignore().handle(event);
            }
        } else {
            ErrorHandlerDialog.showAndWait(event);
        }
    }
}
