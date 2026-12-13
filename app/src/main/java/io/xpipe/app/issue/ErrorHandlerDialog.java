package io.xpipe.app.issue;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.util.Deobfuscator;

import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Region;

import org.kordamp.ikonli.javafx.FontIcon;

import java.util.concurrent.atomic.AtomicReference;

public class ErrorHandlerDialog {

    public static void showAndWait(ErrorEvent event) {
        // There might be unfortunate freezes when there are errors on the platform
        // thread on startup
        if (Platform.isFxApplicationThread() && AppOperationMode.isInStartup()) {
            ErrorAction.ignore().handle(event);
            return;
        }

        try {
            var modal = new AtomicReference<ModalOverlay>();
            var comp = new ErrorHandlerComp(event, () -> {
                AppDialog.hide(modal.get());
            });
            comp.prefWidth(600);
            var headerId = event.isTerminal() ? "terminalErrorOccurred" : "errorOccurred";
            var errorModal = ModalOverlay.of(headerId, comp, new LabelGraphic.NodeGraphic(() -> {
                var graphic = new FontIcon("mdomz-warning");
                graphic.getStyleClass().add("graphic");
                graphic.getStyleClass().add("error");
                return graphic;
            }));
            if (event.getThrowable() != null && event.isReportable()) {
                errorModal.addButton(new ModalButton(
                        "stackTrace",
                        () -> {
                            var detailsModal = ModalOverlay.of("errorDetails", RegionBuilder.of(() -> {
                                var content = createStackTraceContent(event);
                                content.setPrefWidth(650);
                                content.setPrefHeight(750);
                                return content;
                            }));
                            detailsModal.show();
                        },
                        false,
                        false));
            }
            if (event.isReportable()) {
                var reported = new SimpleBooleanProperty();
                errorModal
                        .addButton(new ModalButton(
                                "report",
                                () -> {
                                    if (UserReportComp.show(event, false)) {
                                        reported.set(true);
                                    }
                                },
                                false,
                                false))
                        .augment(button -> button.disableProperty().bind(reported));
                errorModal.addButtonBarComp(RegionBuilder.hspacer());
            }
            var hasCustomActions = event.getCustomActions().size() > 0 || event.getLink() != null;
            var hideOk = hasCustomActions;
            if (!hideOk) {
                errorModal.addButton(ModalButton.ok());
            }
            modal.set(errorModal);
            AppDialog.showAndWait(modal.get());
            if (comp.getTakenAction().getValue() == null) {
                ErrorAction.ignore().handle(event);
                comp.getTakenAction().setValue(ErrorAction.ignore());
            }
        } catch (Throwable t) {
            ErrorAction.ignore().handle(ErrorEventFactory.fromThrowable(t).build());
            ErrorAction.ignore().handle(event);
        }
    }

    private static Region createStackTraceContent(ErrorEvent event) {
        if (event.getThrowable() != null) {
            String stackTrace = Deobfuscator.deobfuscateToString(event.getThrowable());
            if (event.getThrowable() instanceof ProcessOutputException pex && pex.getMessage() != null) {
                stackTrace = stackTrace.replace(event.getThrowable().getMessage(), pex.getDetailedMessage());
            }
            stackTrace = stackTrace.replace("\t", "");
            var tf = new TextArea(stackTrace);
            AppFontSizes.xs(tf);
            tf.setWrapText(true);
            tf.setEditable(false);
            tf.setPadding(new Insets(10, 0, 10, 0));
            return tf;
        }

        return new Region();
    }
}
