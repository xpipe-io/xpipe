package io.xpipe.app.browser;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.platform.GlobalBooleanProperty;
import io.xpipe.app.storage.DataStoreColor;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;

import lombok.Getter;

@Getter
public abstract class BrowserSessionTab {

    // Changed by background threads while the UI adds and removes listeners
    protected final BooleanProperty busy = new GlobalBooleanProperty();
    protected final BrowserAbstractSessionModel<?> browserModel;
    protected final Property<BrowserSessionTab> splitTab = new SimpleObjectProperty<>();

    public BrowserSessionTab(BrowserAbstractSessionModel<?> browserModel) {
        this.browserModel = browserModel;
    }

    public abstract BaseRegionBuilder<?, ?> comp();

    public abstract boolean canImmediatelyClose();

    public abstract void init() throws Exception;

    public abstract void close();

    public abstract ObservableValue<String> getName();

    public abstract String getIcon();

    public String getFontIcon() {
        return null;
    }

    public abstract DataStoreColor getColor();

    public boolean isCloseable() {
        return true;
    }
}
