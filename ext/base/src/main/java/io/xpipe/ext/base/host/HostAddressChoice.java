package io.xpipe.ext.base.host;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.base.HorizontalComp;
import io.xpipe.app.comp.base.IntFieldComp;
import io.xpipe.app.comp.base.LabelComp;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.util.HostAddress;

import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;

import lombok.Builder;
import lombok.Value;

import java.util.ArrayList;

@Builder
@Value
public class HostAddressChoice {

    String nameKey;
    Property<HostAddress> addressProperty;
    Property<Integer> portProperty;
    boolean allowMutation;
    boolean allowMultiple;

    public OptionsBuilder build() {
        var existing = addressProperty.getValue();
        var val = new SimpleObjectProperty<>(existing != null && !existing.isEmpty() ? existing.get() : null);
        var list = FXCollections.observableArrayList(existing != null && !existing.isEmpty() ? existing.getAvailable() : new ArrayList<>());
        // For updating the options builder binding on list change, it doesn't support observable lists
        var listHashProp = new SimpleIntegerProperty(0);
        list.addListener((ListChangeListener<? super String>) c -> {
            listHashProp.set(c.getList().hashCode());
        });
        var options = new OptionsBuilder();
        var addressField = new HostAddressChoiceComp(val, list, allowMutation, allowMultiple).hgrow();
        var locked = !allowMutation && existing != null && existing.isEmpty();
        if (locked) {
            addressField.disable(true);
        }
        var comps = new ArrayList<BaseRegionBuilder<?, ?>>();
        comps.add(addressField);
        if (portProperty != null) {
            var sepLabel = new LabelComp(":")
                    .fontXxl()
                    .padding(new Insets(0, 0, 3, 0));
            var portField = new IntFieldComp(portProperty)
                    .maxWidth(63)
                    .apply(textField -> textField.setAlignment(Pos.BASELINE_CENTER));
            if (locked) {
                portField.disable(true);
            }
            comps.add(sepLabel);
            comps.add(portField);
        }
        var box = new HorizontalComp(comps).spacing(5);
        box.apply(hBox -> {
            hBox.focusedProperty().addListener((obs, oldVal, newVal) -> {
                if (newVal) {
                    hBox.getChildren().getFirst().requestFocus();
                }
            });
        });
        options.nameAndDescription(nameKey != null ? nameKey : "connectionInformation");
        options.addComp(box);
        // Fields that can't be filled out are not required
        if (portProperty != null) {
            options.addProperty(portProperty);
            if (!locked) {
                options.nonNull();
            }
        }
        options.addProperty(val);
        if (!locked) {
            options.nonNull();
        }
        options.addProperty(listHashProp);
        options.bind(
                () -> {
                    // Keep the unknown address instead of clearing it
                    if (locked) {
                        return addressProperty.getValue();
                    }

                    var fullList = new ArrayList<>(list);
                    if (val.getValue() != null && !fullList.contains(val.getValue())) {
                        fullList.add(val.getValue());
                    }

                    TrackEvent.withTrace("Host address update")
                            .tag("address", val.getValue())
                            .tag("list", fullList)
                            .handle();

                    return HostAddress.of(val.getValue(), fullList);
                },
                addressProperty);
        return options;
    }
}
