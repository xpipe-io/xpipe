package io.xpipe.app.core.window;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.PlatformInit;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.util.ThreadHelper;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class AppDialog {

    // Each index up to this is bound to an overlay layer, overlays beyond it are queued until a slot is free
    public static final int MAX_SHOWN_OVERLAYS = 6;

    private static final ObservableList<ModalOverlay> modalOverlays = FXCollections.observableArrayList();

// For debugging dialog states
//    static {
//        modalOverlays.addListener(new ListChangeListener<>() {
//
//            @Override
//            public void onChanged(Change<? extends ModalOverlay> c) {
//                System.out.println(c.getList().stream().map(modalOverlay -> modalOverlay != null ?
//                        modalOverlay.getTitle().getValue() : null).toList());
//            }
//        });
//    }

    public static ObservableList<ModalOverlay> getModalOverlaysRaw() {
        return modalOverlays;
    }

    public static void closeAllModalOverlays() {
        synchronized (modalOverlays) {
            modalOverlays.clear();
        }
    }


    public static List<ModalOverlay> getCurrentModalOverlays() {
        synchronized (modalOverlays) {
            var copy = new ArrayList<>(modalOverlays);
            return copy.stream().filter(modalOverlay -> modalOverlay != null).toList();
        }
    }

    public static void waitForAllDialogsClose() {
        while (!modalOverlays.isEmpty()) {
            ThreadHelper.sleep(10);
        }
    }

    private static void waitForDialogClose(ModalOverlay overlay) {
        while (modalOverlays.contains(overlay)) {
            ThreadHelper.sleep(10);
        }
    }

    public static void show(ModalOverlay o) {
        show(o, false);
    }

    public static void hide(ModalOverlay o) {
        // indexOf(null) would match an empty slot
        if (o == null) {
            return;
        }

        PlatformThread.runLaterIfNeeded(() -> {
            synchronized (modalOverlays) {
                var index = modalOverlays.indexOf(o);
                if (index == -1) {
                    return;
                }

                // Never shift indices of other overlays as each index is bound to an overlay layer
                // Only trim trailing empty slots
                var queuedIndex = -1;
                if (index < MAX_SHOWN_OVERLAYS) {
                    for (int i = MAX_SHOWN_OVERLAYS; i < modalOverlays.size(); i++) {
                        if (modalOverlays.get(i) != null) {
                            queuedIndex = i;
                            break;
                        }
                    }
                }

                // Queued overlays are not bound to a layer yet, so they can be moved into the free slot
                if (queuedIndex != -1) {
                    modalOverlays.set(index, modalOverlays.get(queuedIndex));
                    modalOverlays.remove(queuedIndex);
                } else {
                    modalOverlays.set(index, null);
                }
                while (!modalOverlays.isEmpty() && modalOverlays.getLast() == null) {
                    modalOverlays.removeLast();
                }
            }
        });
    }

    private static void addOverlay(ModalOverlay o) {
        if (modalOverlays.contains(o)) {
            return;
        }

        // Appending keeps a new overlay on top, an empty slot is only used if it would not be shown otherwise
        if (modalOverlays.size() >= MAX_SHOWN_OVERLAYS) {
            var free = modalOverlays.subList(0, MAX_SHOWN_OVERLAYS).lastIndexOf(null);
            if (free != -1) {
                modalOverlays.set(free, o);
                return;
            }
        }

        modalOverlays.add(o);
    }

    public static void showAndWait(ModalOverlay o) {
        show(o, true);
    }

    public static void show(ModalOverlay o, boolean wait) {
        PlatformInit.init(true);
        AppMainWindow.init(true);

        if (!Platform.isFxApplicationThread()) {
            PlatformThread.runLaterIfNeededBlocking(() -> {
                synchronized (modalOverlays) {
                    addOverlay(o);
                }
            });
            if (wait) {
                waitForDialogClose(o);
            }
            ThreadHelper.sleep(200);
        } else {
            var key = new Object();
            // The nested loop might not have been entered, and exiting a loop that does not exist fails
            var inNestedLoop = new AtomicBoolean();
            PlatformThread.runLaterIfNeededBlocking(() -> {
                synchronized (modalOverlays) {
                    addOverlay(o);
                    modalOverlays.addListener(new ListChangeListener<>() {
                        @Override
                        public void onChanged(Change<? extends ModalOverlay> c) {
                            if (!c.getList().contains(o)) {
                                var transition = new PauseTransition(Duration.millis(200));
                                transition.setOnFinished(e -> {
                                    if (inNestedLoop.get()) {
                                        PlatformThread.exitNestedEventLoop(key);
                                    }
                                });
                                transition.play();
                                modalOverlays.removeListener(this);
                            }
                        }
                    });
                }
            });
            if (wait) {
                // Busy waiting on the platform thread would block the dialog from ever closing
                if (!Platform.canStartNestedEventLoop()) {
                    TrackEvent.warn("Unable to wait for dialog close as no nested event loop can be started");
                    return;
                }

                inNestedLoop.set(true);
                try {
                    PlatformThread.enterNestedEventLoop(key);
                } finally {
                    inNestedLoop.set(false);
                }
            }
        }
    }

    public static BaseRegionBuilder<?, ?> dialogTextKey(String s) {
        return dialogText(AppI18n.observable(s));
    }

    public static BaseRegionBuilder<?, ?> dialogText(String s) {
        return RegionBuilder.of(() -> {
                    var text = new Text(s);
                    text.getStyleClass().add("dialog-text");
                    var sp = new StackPane(text);
                    text.wrappingWidthProperty().bind(sp.prefWidthProperty());
                    return sp;
                })
                .prefWidth(450);
    }

    public static BaseRegionBuilder<?, ?> dialogText(ObservableValue<String> s) {
        return RegionBuilder.of(() -> {
                    var text = new Text();
                    text.getStyleClass().add("dialog-text");
                    text.textProperty().bind(s);
                    var sp = new StackPane(text);
                    text.wrappingWidthProperty().bind(sp.prefWidthProperty());
                    return sp;
                })
                .prefWidth(450);
    }

    public static void information(String translationKey) {
        var content = dialogTextKey(translationKey + "Content");
        var modal = ModalOverlay.of(translationKey + "Title", content);
        modal.addButton(ModalButton.ok());
        show(modal);
    }

    public static boolean confirm(String translationKey) {
        var confirmed = new AtomicBoolean(false);
        var content = dialogTextKey(translationKey + "Content");
        var modal = ModalOverlay.of(translationKey + "Title", content);
        modal.addButton(ModalButton.cancel());
        modal.addButton(ModalButton.ok(() -> confirmed.set(true)));
        showAndWait(modal);
        return confirmed.get();
    }

    public static boolean confirm(String titleKey, ObservableValue<String> content) {
        var confirmed = new AtomicBoolean(false);
        var modal = ModalOverlay.of(titleKey, dialogText(content));
        modal.addButton(ModalButton.cancel());
        modal.addButton(ModalButton.ok(() -> confirmed.set(true)));
        showAndWait(modal);
        return confirmed.get();
    }
}
