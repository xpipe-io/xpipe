package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.HorizontalComp;
import io.xpipe.app.comp.base.IconButtonComp;
import io.xpipe.app.comp.base.ListBoxViewComp;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.comp.base.TileButtonComp;
import io.xpipe.app.comp.base.VerticalComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.identity.IdentityMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.OptionsBuilder;

import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.scene.control.TextField;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class IdentitiesCategory extends AppPrefsCategory {

    @Override
    protected String getId() {
        return "identities";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2a-account-multiple-outline");
    }

    @Override
    protected BaseRegionBuilder<?, ?> create() {
        return new OptionsBuilder()
                .title("identityModes")
                .sub(new OptionsBuilder()
                        .nameAndDescription("identityModesList")
                        .addComp(createIdentityModes().maxWidth(getCompWidth())))
                .buildComp();
    }

    private BaseRegionBuilder<?, ?> createIdentityModes() {
        var modes = FXCollections.<IdentityMode>observableArrayList();
        Listeners.subscribeWeak(modes, AppPrefs.get().identityModes(), (l, v) -> l.setAll(IdentityMode.getAll()));
        Listeners.listenWeak(modes, AppPrefs.get().agent(), (l, v) -> l.setAll(IdentityMode.getAll()));
        var list = new ListBoxViewComp<>(modes, modes, mode -> createIdentityModeEntry(mode), false);

        var add = new TileButtonComp("addIdentityMode", "addIdentityModeDescription", "mdi2a-account-plus", e -> {
            editIdentityModeName(null, name -> {
                var nl = new ArrayList<>(AppPrefs.get().identityModes().getValue());
                nl.add(IdentityMode.createCustom(name));
                AppPrefs.get().identityModes.setValue(nl);
            });
            e.consume();
        });
        add.maxWidth(2000);

        var vbox = new VerticalComp(List.of(RegionBuilder.vspacer(10), list, RegionBuilder.hseparator(), add));
        vbox.spacing(10);
        return vbox;
    }

    private BaseRegionBuilder<?, ?> createIdentityModeEntry(IdentityMode mode) {
        var delete = new IconButtonComp(new LabelGraphic.IconGraphic("mdal-delete_outline"), () -> {
            if (!AppDialog.confirm("identityModeDeletion")) {
                return;
            }

            var nl = new ArrayList<>(AppPrefs.get().identityModes().getValue());
            nl.remove(mode);
            AppPrefs.get().identityModes.setValue(nl);
        });
        delete.describe(d -> d.nameKey("delete"));
        delete.disable(new ReadOnlyBooleanWrapper(mode.isBuiltIn()));
        // The tile aligns its right content at the top, so stretch it to center the button vertically
        var buttons = new HorizontalComp(List.of(delete));
        buttons.apply(struc -> struc.setFillHeight(true));

        var tile = new TileButtonComp(
                mode.getDisplayName(), mode.getDescription(), new ReadOnlyStringWrapper(mode.getIcon()), e -> {
            // Built-in modes can't be renamed
            if (!mode.isBuiltIn()) {
                editIdentityModeName(mode.getName(), name -> {
                    var nl = new ArrayList<>(AppPrefs.get().identityModes().getValue());
                    nl.set(nl.indexOf(mode), mode.toBuilder().name(name).build());
                    AppPrefs.get().identityModes.setValue(nl);
                });
            }
            e.consume();
        });
        tile.setRight(buttons);
        tile.setIconSize(1.0);
        tile.maxWidth(2000);
        return tile;
    }

    private void editIdentityModeName(String existing, Consumer<String> onConfirm) {
        var name = new SimpleStringProperty(existing);
        var modal = ModalOverlay.of(
                "identityModeName",
                RegionBuilder.of(() -> {
                            var field = new TextField();
                            field.textProperty().bindBidirectional(name);
                            field.promptTextProperty().bind(AppI18n.observable("identityModeNamePrompt"));
                            return field;
                        })
                        .prefWidth(350));
        modal.withDefaultButtons(() -> {
            if (name.get() == null || name.get().isBlank()) {
                return;
            }

            var trimmed = name.get().strip();
            if (trimmed.equals(existing)) {
                return;
            }

            var duplicate = IdentityMode.getAll().stream()
                    .anyMatch(mode -> mode.getDisplayName().getValue().equalsIgnoreCase(trimmed));
            if (duplicate) {
                throw ErrorEventFactory.expected(
                        new IllegalArgumentException("An identity mode named " + trimmed + " already exists"));
            }

            onConfirm.accept(trimmed);
        });
        modal.show();
    }
}
