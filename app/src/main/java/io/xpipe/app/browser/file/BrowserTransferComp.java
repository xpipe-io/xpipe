package io.xpipe.app.browser.file;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppWindowCorners;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.scene.control.ContentDisplay;
import javafx.scene.image.Image;
import javafx.scene.input.*;
import javafx.scene.layout.Region;
import javafx.scene.text.TextAlignment;

import org.kordamp.ikonli.javafx.FontIcon;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

public class BrowserTransferComp extends SimpleRegionBuilder {

    private final BrowserTransferModel model;

    public BrowserTransferComp(BrowserTransferModel model) {
        this.model = model;
    }

    @Override
    protected Region createSimple() {
        var background = new LabelComp(
                        AppI18n.observable("transferDescription"),
                        new ReadOnlyObjectWrapper<>(
                                new LabelGraphic.NodeGraphic(() -> new FontIcon("mdi2d-download-outline"))))
                .apply(struc -> struc.setWrapText(true))
                .apply(struc -> struc.setTextAlignment(TextAlignment.CENTER))
                .apply(struc -> struc.setContentDisplay(ContentDisplay.TOP))
                .visible(model.getEmpty());
        var backgroundStack =
                new StackComp(List.of(background)).style("color-box").style("download-background");
        backgroundStack.apply(struc -> AppWindowCorners.bindBottomCorner(struc, 4));

        var binding = DerivedObservableList.wrap(model.getItems(), true)
                .mapped(item -> item.getBrowserEntry())
                .getList();
        var list = new BrowserFileSelectionListComp(binding, entry -> {
                    var sourceItem = model.getCurrentItems().stream()
                            .filter(item -> item.getBrowserEntry() == entry)
                            .findAny();
                    if (sourceItem.isEmpty()) {
                        return new ReadOnlyStringWrapper("?");
                    }
                    synchronized (sourceItem.get().getProgress()) {
                        return Bindings.createStringBinding(
                                () -> {
                                    var p = sourceItem.get().getProgress().getValue();
                                    if (p == null || p.getTotal() == 0) {
                                        return entry.getFileName();
                                    }

                                    var hideProgress = sourceItem
                                            .get()
                                            .getDownloadFinished()
                                            .get();
                                    var share = p.getTransferred() * 100 / p.getTotal();
                                    var progressSuffix = hideProgress ? "" : " " + share + "%";
                                    return entry.getFileName() + progressSuffix;
                                },
                                sourceItem.get().getProgress());
                    }
                })
                .vgrow();
        var dragNotice = new LabelComp(
                        AppI18n.observable("dragLocalFiles"),
                        new ReadOnlyObjectWrapper<>(
                                new LabelGraphic.NodeGraphic(() -> new FontIcon("mdi2h-hand-back-left-outline"))))
                .apply(struc -> struc.setWrapText(true))
                .hide(Bindings.or(model.getEmpty(), model.getTransferring()));

        var clearButton = new IconButtonComp("mdi2c-close", () -> {
                    ThreadHelper.runAsync(() -> {
                        model.clear(true);
                    });
                })
                .hide(Bindings.or(model.getEmpty(), model.getTransferring()))
                .describe(d -> d.nameKey("clearTransferDescription"));

        var downloadButton = new IconButtonComp("mdi2f-folder-move-outline", null)
                .apply(struc -> {
                    // The action event does not carry modifiers, so remember them from the click that fires it
                    // A release only fires the action if the button is still armed, i.e. the mouse was not dragged off
                    var shiftClick = new AtomicBoolean();
                    struc.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
                        shiftClick.set(e.getButton() == MouseButton.PRIMARY && e.isShiftDown() && struc.isArmed());
                    });
                    struc.setOnAction(e -> {
                        var open = !shiftClick.getAndSet(false);
                        ThreadHelper.runAsync(() -> {
                            model.transferToDownloads(open);
                        });
                        e.consume();
                    });
                })
                .hide(Bindings.or(model.getEmpty(), model.getTransferring()))
                .describe(d -> d.nameKey("downloadStageDescription"));

        var bottom = new HorizontalComp(List.of(
                RegionBuilder.hspacer(),
                dragNotice,
                RegionBuilder.hspacer(),
                downloadButton,
                RegionBuilder.hspacer(4),
                clearButton));
        var listBox = new VerticalComp(List.of(list, bottom))
                .spacing(5)
                .padding(new Insets(10, 10, 5, 10))
                .apply(struc -> struc.setMinHeight(200))
                .apply(struc -> struc.setMaxHeight(200));
        var stack = new StackComp(List.of(backgroundStack, listBox)).apply(struc -> {
            struc.addEventFilter(DragEvent.DRAG_ENTERED, event -> {
                struc.pseudoClassStateChanged(PseudoClass.getPseudoClass("drag-over"), true);
            });
            struc.addEventFilter(
                    DragEvent.DRAG_EXITED,
                    event -> struc.pseudoClassStateChanged(PseudoClass.getPseudoClass("drag-over"), false));
            struc.setOnDragOver(event -> {
                // Accept drops from inside the app window
                if (event.getGestureSource() != null && event.getGestureSource() != struc) {
                    event.acceptTransferModes(TransferMode.ANY);
                    event.consume();
                }
            });
            struc.setOnDragDropped(event -> {
                // Accept drops from inside the app window
                if (event.getGestureSource() != null) {
                    var drag = BrowserClipboard.retrieveDrag(event.getDragboard());
                    if (drag == null) {
                        return;
                    }

                    if (!(model.getBrowserSessionModel().getSelectedEntry().getValue()
                            instanceof BrowserFileSystemTabModel fileSystemModel)) {
                        return;
                    }

                    var files = drag.getEntries();
                    model.drop(fileSystemModel, files);
                    event.setDropCompleted(true);
                    event.consume();
                }
            });
            struc.setOnDragDetected(event -> {
                var items = model.getCurrentItems();
                var selected =
                        items.stream().map(item -> item.getBrowserEntry()).toList();
                var files = items.stream()
                        .filter(item -> item.getDownloadFinished().get())
                        .map(item -> {
                            try {
                                var file = item.getLocalFile();
                                if (!Files.exists(file)) {
                                    return Optional.<File>empty();
                                }

                                return Optional.of(file.toRealPath().toFile());
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            }
                        })
                        .flatMap(Optional::stream)
                        .toList();
                if (files.isEmpty()) {
                    return;
                }

                var cc = new ClipboardContent();
                cc.putFiles(files);
                Dragboard db = struc.startDragAndDrop(TransferMode.COPY);
                db.setContent(cc);

                Image image = BrowserFileSelectionListComp.snapshot(FXCollections.observableList(selected));
                db.setDragView(image, -20, 15);

                event.setDragDetect(true);
                event.consume();
            });
            struc.setOnDragDone(event -> {
                if (!event.isAccepted()) {
                    return;
                }

                // The files might not have been transferred yet
                // We can't listen to this, so just don't delete them
                model.clear(false);
                event.consume();
            });
        });

        stack.apply(struc -> {
            Listeners.listenWeak(struc, model.getBrowserSessionModel().getDraggingFiles(), (s, newValue) -> {
                s.pseudoClassStateChanged(PseudoClass.getPseudoClass("highlighted"), newValue);
            });
        });

        var r = stack.style("transfer").build();
        return r;
    }
}
