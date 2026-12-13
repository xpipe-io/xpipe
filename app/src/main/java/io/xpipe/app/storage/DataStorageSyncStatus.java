package io.xpipe.app.storage;

import io.xpipe.app.platform.LabelGraphic;

import javafx.beans.value.ObservableValue;

import lombok.Value;

@Value
public class DataStorageSyncStatus {

    ObservableValue<String> text;
    ObservableValue<String> description;
    LabelGraphic graphic;
}
