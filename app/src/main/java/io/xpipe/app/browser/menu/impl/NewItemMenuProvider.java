package io.xpipe.app.browser.menu.impl;

import io.xpipe.app.browser.action.impl.NewDirectoryActionProvider;
import io.xpipe.app.browser.action.impl.NewFileActionProvider;
import io.xpipe.app.browser.action.impl.NewLinkActionProvider;
import io.xpipe.app.browser.file.BrowserEntry;
import io.xpipe.app.browser.file.BrowserFileSystemTabModel;
import io.xpipe.app.browser.icon.BrowserIcons;
import io.xpipe.app.browser.menu.BrowserMenuBranchProvider;
import io.xpipe.app.browser.menu.BrowserMenuCategory;
import io.xpipe.app.browser.menu.BrowserMenuLeafProvider;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.util.FilePath;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.TextField;

import java.util.List;

public class NewItemMenuProvider implements BrowserMenuBranchProvider {

    @Override
    public LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2p-plus-box-outline");
    }

    @Override
    public BrowserMenuCategory getCategory() {
        return BrowserMenuCategory.ACTION;
    }

    @Override
    public ObservableValue<String> getName(BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
        return AppI18n.observable("new");
    }

    @Override
    public boolean acceptsEmptySelection() {
        return true;
    }

    @Override
    public List<BrowserMenuLeafProvider> getBranchingActions(
            BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
        return List.of(
                new BrowserMenuLeafProvider() {
                    @Override
                    public void execute(BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
                        var name = new SimpleStringProperty();
                        var modal = ModalOverlay.of(
                                "newFile",
                                RegionBuilder.of(() -> {
                                            var creationName = new TextField();
                                            creationName.textProperty().bindBidirectional(name);
                                            return creationName;
                                        })
                                        .prefWidth(350));
                        modal.withDefaultButtons(() -> {
                            if (name.getValue() == null || name.getValue().isBlank()) {
                                return;
                            }

                            var fixedFiles = entries.stream()
                                    .map(browserEntry ->
                                            browserEntry.getRawFileEntry().getKind() == FileKind.DIRECTORY
                                                    ? browserEntry
                                                            .getRawFileEntry()
                                                            .getPath()
                                                    : browserEntry
                                                            .getRawFileEntry()
                                                            .getPath()
                                                            .getParent())
                                    .distinct()
                                    .toList();
                            var builder = NewFileActionProvider.Action.builder();
                            builder.initFiles(model, fixedFiles);
                            builder.name(name.getValue().strip());
                            builder.build().executeAsync();
                        });
                        modal.show();
                    }

                    @Override
                    public LabelGraphic getIcon() {
                        return new LabelGraphic.CompGraphic(BrowserIcons.createDefaultFileIcon());
                    }

                    @Override
                    public ObservableValue<String> getName(
                            BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
                        return AppI18n.observable("file");
                    }
                },
                new BrowserMenuLeafProvider() {
                    @Override
                    public void execute(BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
                        var name = new SimpleStringProperty();
                        var modal = ModalOverlay.of(
                                "newDirectory",
                                RegionBuilder.of(() -> {
                                            var creationName = new TextField();
                                            creationName.textProperty().bindBidirectional(name);
                                            return creationName;
                                        })
                                        .prefWidth(350));
                        modal.withDefaultButtons(() -> {
                            if (name.getValue() == null || name.getValue().isBlank()) {
                                return;
                            }

                            var fixedFiles = entries.stream()
                                    .map(browserEntry ->
                                            browserEntry.getRawFileEntry().getKind() == FileKind.DIRECTORY
                                                    ? browserEntry
                                                            .getRawFileEntry()
                                                            .getPath()
                                                    : browserEntry
                                                            .getRawFileEntry()
                                                            .getPath()
                                                            .getParent())
                                    .distinct()
                                    .toList();
                            var builder = NewDirectoryActionProvider.Action.builder();
                            builder.initFiles(model, fixedFiles);
                            builder.name(name.getValue().strip());
                            builder.build().executeAsync();
                        });
                        modal.show();
                    }

                    @Override
                    public LabelGraphic getIcon() {
                        return new LabelGraphic.CompGraphic(BrowserIcons.createDefaultDirectoryIcon());
                    }

                    @Override
                    public ObservableValue<String> getName(
                            BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
                        return AppI18n.observable("directory");
                    }
                },
                new BrowserMenuLeafProvider() {
                    @Override
                    public void execute(BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
                        var linkName = new SimpleStringProperty();
                        var target = new SimpleStringProperty();
                        var modal = ModalOverlay.of(
                                "newLink",
                                new OptionsBuilder()
                                        .name("linkName")
                                        .addString(linkName)
                                        .name("targetPath")
                                        .addString(target)
                                        .buildComp()
                                        .prefWidth(350));
                        modal.withDefaultButtons(() -> {
                            if (linkName.getValue() == null
                                    || linkName.getValue().isBlank()
                                    || target.getValue() == null
                                    || target.getValue().isBlank()) {
                                return;
                            }

                            var fixedFiles = entries.stream()
                                    .map(browserEntry ->
                                            browserEntry.getRawFileEntry().getKind() == FileKind.DIRECTORY
                                                    ? browserEntry
                                                            .getRawFileEntry()
                                                            .getPath()
                                                    : browserEntry
                                                            .getRawFileEntry()
                                                            .getPath()
                                                            .getParent())
                                    .distinct()
                                    .toList();
                            var builder = NewLinkActionProvider.Action.builder();
                            builder.initFiles(model, fixedFiles);
                            builder.name(linkName.getValue().strip());
                            builder.target(FilePath.of(target.getValue()));
                            builder.build().executeAsync();
                        });
                        modal.show();
                    }

                    @Override
                    public boolean isApplicable(BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
                        return model.getFileSystem().supportsLinkCreation();
                    }

                    @Override
                    public LabelGraphic getIcon() {
                        return new LabelGraphic.CompGraphic(BrowserIcons.createDefaultFileIcon());
                    }

                    @Override
                    public ObservableValue<String> getName(
                            BrowserFileSystemTabModel model, List<BrowserEntry> entries) {
                        return AppI18n.observable("symbolicLink");
                    }
                });
    }
}
