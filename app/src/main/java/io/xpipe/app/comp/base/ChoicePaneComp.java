package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.MenuHelper;
import io.xpipe.app.platform.PlatformThread;

import javafx.application.Platform;
import javafx.beans.property.Property;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.scene.control.ComboBox;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import lombok.Setter;
import lombok.Value;

import java.util.HashMap;
import java.util.List;
import java.util.function.Function;

public class ChoicePaneComp extends RegionBuilder<VBox> {

    private final List<Entry> entries;
    private final Property<Entry> selected;

    @Setter
    private Function<ComboBox<Entry>, Region> transformer = c -> c;

    public ChoicePaneComp(List<Entry> entries, Property<Entry> selected) {
        this.entries = entries;
        this.selected = selected;
    }

    private static StringConverter<Entry> createConverter() {
        return new StringConverter<>() {
            @Override
            public String toString(Entry object) {
                if (object == null || object.getName() == null) {
                    return "";
                }

                return object.getName().getValue();
            }

            @Override
            public Entry fromString(String string) {
                throw new UnsupportedOperationException();
            }
        };
    }

    @Override
    public VBox createSimple() {
        var list = FXCollections.observableArrayList(entries);
        var cb = MenuHelper.<Entry>createComboBox();
        cb.setItems(list);
        cb.setOnKeyPressed(event -> {
            if (!cb.isShowing() && event.getCode().equals(KeyCode.ENTER)) {
                cb.show();
                event.consume();
            }
        });
        cb.getSelectionModel().select(selected.getValue());

        cb.setConverter(createConverter());

        // Reset converter on language change to force an update
        // This does not work properly in older JFX versions, see JDK-8384006
        Listeners.subscribeWeak(cb, AppI18n.activeLanguage(), (box, v) -> {
            Platform.runLater(() -> {
                box.setConverter(createConverter());
            });
        });

        var vbox = new VBox(transformer.apply(cb));
        vbox.setFillWidth(true);
        vbox.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                vbox.getChildren().getFirst().requestFocus();
            }
        });

        cb.prefWidthProperty().bind(vbox.widthProperty());

        var regionMap = new HashMap<Entry, Region>();
        cb.valueProperty().subscribe(n -> {
            if (n == null) {
                if (vbox.getChildren().size() > 1) {
                    vbox.getChildren().remove(1);
                }
            } else {
                var region = regionMap.computeIfAbsent(
                        n, entry -> entry.getComp() != null ? entry.getComp().build() : null);
                if (vbox.getChildren().size() == 1 && region != null) {
                    vbox.getChildren().add(region);
                } else if (region != null) {
                    vbox.getChildren().set(1, region);
                } else if (vbox.getChildren().size() > 1) {
                    vbox.getChildren().remove(1);
                }
            }
        });

        cb.showingProperty().addListener((observable, oldValue, newValue) -> {
            if (!newValue && vbox.getChildren().size() > 1) {
                vbox.getChildren().get(1).requestFocus();
            }
        });

        cb.valueProperty().addListener((observable, oldValue, newValue) -> {
            selected.setValue(newValue);
        });
        Listeners.subscribeWeak(cb, selected, (box, val) -> {
            PlatformThread.runLaterIfNeeded(() -> box.valueProperty().set(val));
        });

        vbox.getStyleClass().add("choice-pane-comp");

        return vbox;
    }

    @Value
    public static class Entry {
        ObservableValue<String> name;
        BaseRegionBuilder<?, ?> comp;
    }
}
